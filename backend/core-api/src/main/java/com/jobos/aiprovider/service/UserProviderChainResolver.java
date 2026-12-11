package com.jobos.aiprovider.service;

import com.jobos.aiprovider.adapter.CloudProviderFactory;
import com.jobos.aiprovider.catalog.ModelCatalog;
import com.jobos.aiprovider.catalog.ModelCatalog.Candidate;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.aiprovider.entity.UserAiProvider;
import com.jobos.aiprovider.entity.UserAiRouting;
import com.jobos.aiprovider.repository.UserAiProviderRepository;
import com.jobos.aiprovider.repository.UserAiRoutingRepository;
import com.jobos.common.ai.AiCallContext;
import com.jobos.common.ai.AiCapability;
import com.jobos.common.ai.AiProvider;
import com.jobos.common.ai.AiTaskType;
import com.jobos.common.ai.UserProviderChain;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Builds the user's cloud chain for one call: only providers they added and left enabled, ordered
 * best model first by the catalog, with their own overrides applied, capped at a sensible number
 * of attempts. Keys are decrypted here, at the moment of use, once per provider per call, and
 * live only inside the returned objects. Nothing here may break an AI call: any provider whose
 * key cannot be used is skipped and the rest of the chain (and the local model) still answer.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class UserProviderChainResolver implements UserProviderChain {

    private final UserAiProviderService providerService;
    private final UserAiProviderRepository providerRepository;
    private final UserAiRoutingRepository routingRepository;
    private final ModelCatalog catalog;
    private final CloudProviderFactory factory;

    // Optional only for legacy direct-construction unit tests; Spring always injects this bean.
    @org.springframework.beans.factory.annotation.Autowired
    private LiveModelInventory inventory;

    @Override
    public Policy policy(AiCallContext ctx) {
        if(ctx.task().isPinnedToDefaultProvider()) return new Policy("LOCAL_ONLY",null);
        var pin=routingRepository.findByUserIdAndTask(ctx.userId(),ctx.task()).orElse(null);
        if(pin!=null&&pin.isLocalOnly()) return new Policy("LOCAL_ONLY",pin.getModelId());
        if(!providerService.isCloudEnabled(ctx.userId())) return new Policy("PRIVACY_LOCAL",null);
        if(pin!=null&&pin.getProviderId()!=null) return new Policy("CLOUD_PIN",pin.getModelId());
        return Policy.AUTO;
    }

    @Override
    public List<AiProvider> candidatesFor(AiCallContext ctx, AiCapability capability) {
        // Embeddings are pinned local, and cloud providers here only do chat and JSON.
        if (ctx.task().isPinnedToDefaultProvider() || capability == AiCapability.EMBEDDING) {
            return List.of();
        }
        UUID userId = ctx.userId();
        if (!providerService.isCloudEnabled(userId)) {
            return List.of();
        }

        var pin=routingRepository.findByUserIdAndTask(userId,ctx.task()).orElse(null);
        if(pin!=null&&pin.isLocalOnly()) return List.of();
        Map<ProviderType, UserAiProvider> enabled = new EnumMap<>(ProviderType.class);
        for (UserAiProvider provider : providerRepository.findByUserIdOrderByCreatedAtAsc(userId)) {
            if (provider.isEnabled() && (pin==null || pin.getProviderId()==null || pin.getProviderId().equals(provider.getId()))) {
                enabled.put(provider.getProviderType(), provider);
            }
        }
        if (enabled.isEmpty()) {
            return List.of();
        }

        // Exact model requests do not depend on model inventory or try a different model.
        if(pin!=null&&pin.getProviderId()!=null&&pin.getModelId()!=null){
            var row=enabled.values().iterator().next();
            try{
                String key=providerService.decryptApiKey(row);
                if(inventory!=null){
                    if(!inventory.allowed(row,key,pin.getModelId())) return List.of();
                    return List.of(factory.bind(row.getProviderType(),key,pin.getModelId(),inventory.failureHandler(row,key,pin.getModelId())));
                }
                return List.of(factory.bind(row.getProviderType(),key,pin.getModelId()));
            }catch(RuntimeException failure){return List.of();}
        }
        Map<ProviderType, String> keys = new EnumMap<>(ProviderType.class);
        List<Candidate> ranked;
        if (inventory == null) {
            ranked = applyModelOverrides(catalog.rank(ctx.task(), enabled.keySet()), enabled);
        } else {
            Map<ProviderType, List<String>> live = new EnumMap<>(ProviderType.class);
            for (var entry : enabled.entrySet()) {
                try {
                    String secret = providerService.decryptApiKey(entry.getValue());
                    var found = inventory.get(entry.getValue(), secret);
                    if ("AUTH".equals(found.reason()) || "RATE_LIMIT".equals(found.reason())) continue;
                    keys.put(entry.getKey(), secret);
                    // Static catalog is an explicitly unverified fallback only when discovery itself fails.
                    List<String> models = found.status() == LiveModelInventory.Status.UNAVAILABLE
                            ? catalog.modelOptions().getOrDefault(entry.getKey(), List.of()) : found.models();
                    live.put(entry.getKey(), models);
                } catch (RuntimeException e) {
                    log.warn("Skipping {} during inventory resolution ({})", entry.getKey(), e.getClass().getSimpleName());
                }
            }
            enabled.keySet().retainAll(keys.keySet());
            ranked = new ArrayList<>(catalog.rankLive(ctx.task(), live));
            // Try an explicit provider default first within its provider, retaining live alternatives.
            for (var entry : enabled.entrySet()) {
                String override = entry.getValue().getDefaultModel();
                if (override == null) continue;
                int index = -1;
                for (int i = 0; i < ranked.size(); i++) {
                    if (ranked.get(i).provider() == entry.getKey()) { index = i; break; }
                }
                ranked.removeIf(c -> c.provider() == entry.getKey() && c.model().equals(override));
                ranked.add(index < 0 ? ranked.size() : Math.min(index, ranked.size()),
                        new Candidate(entry.getKey(), LiveModelInventory.tier(override), override));
            }
            // A manual provider default is still a preference, even if omitted from the list.
            for (var entry : enabled.entrySet()) {
                String override = entry.getValue().getDefaultModel();
                if (override != null && ranked.stream().noneMatch(c -> c.provider() == entry.getKey()))
                    ranked.add(new Candidate(entry.getKey(), LiveModelInventory.tier(override), override));
            }
        }
        ranked = pinnedProviderFirst(ranked, userId, ctx.task(), enabled);
        List<AiProvider> chain = new ArrayList<>();
        for (Candidate candidate : ranked) {
            if (chain.size() >= catalog.maxCloudAttempts()) {
                break;
            }
            try {
                String key = keys.get(candidate.provider());
                if (key == null) {
                    key = providerService.decryptApiKey(enabled.get(candidate.provider()));
                    keys.put(candidate.provider(), key);
                }
                if (inventory != null) {
                    UserAiProvider row = enabled.get(candidate.provider());
                    if (!inventory.allowed(row, key, candidate.model())) continue;
                    chain.add(factory.bind(candidate.provider(), key, candidate.model(),
                            inventory.failureHandler(row, key, candidate.model())));
                } else {
                    chain.add(factory.bind(candidate.provider(), key, candidate.model()));
                }
            } catch (RuntimeException e) {
                // Only the exception type is logged: never a message, and never anything key-shaped.
                log.warn("Skipping {} for task {}: its stored key or model could not be used ({})",
                        candidate.provider(), ctx.task(), e.getClass().getSimpleName());
            }
        }
        return chain;
    }

    /**
     * A user-set default model replaces that provider's whole tier ladder with a single entry,
     * placed where the provider first appeared in the ranking.
     */
    private List<Candidate> applyModelOverrides(List<Candidate> ranked, Map<ProviderType, UserAiProvider> enabled) {
        Set<ProviderType> overrideUsed = new HashSet<>();
        List<Candidate> adjusted = new ArrayList<>();
        for (Candidate candidate : ranked) {
            String override = enabled.get(candidate.provider()).getDefaultModel();
            if (override == null) {
                adjusted.add(candidate);
            } else if (overrideUsed.add(candidate.provider())) {
                adjusted.add(new Candidate(candidate.provider(), candidate.tier(), override));
            }
        }
        return adjusted;
    }

    /** An optional per-task pin moves one provider's models to the front; the rest stay behind it. */
    private List<Candidate> pinnedProviderFirst(List<Candidate> ranked, UUID userId, AiTaskType task,
                                                Map<ProviderType, UserAiProvider> enabled) {
        Optional<UserAiRouting> pin = routingRepository.findByUserIdAndTask(userId, task);
        if (pin.isEmpty() || pin.get().getProviderId() == null) {
            return ranked;
        }
        ProviderType pinned = enabled.values().stream()
                .filter(p -> pin.get().getProviderId().equals(p.getId()))
                .map(UserAiProvider::getProviderType)
                .findFirst()
                .orElse(null);
        if (pinned == null) {
            return ranked;
        }
        List<Candidate> reordered = new ArrayList<>();
        String selectedModel = pin.get().getModelId();
        if (selectedModel != null) {
            // Per-task choice wins even over the provider-wide model override.
            // If it fails, use the normal ranked alternatives, without retrying that same model.
            reordered.add(new Candidate(pinned, com.jobos.aiprovider.catalog.ModelTier.BALANCED, selectedModel));
            ranked.stream().filter(c -> !(c.provider() == pinned && c.model().equals(selectedModel)))
                    .forEach(reordered::add);
        } else {
            ranked.stream().filter(c -> c.provider() == pinned).forEach(reordered::add);
            ranked.stream().filter(c -> c.provider() != pinned).forEach(reordered::add);
        }
        return reordered;
    }
}
