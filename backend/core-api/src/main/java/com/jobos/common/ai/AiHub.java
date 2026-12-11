package com.jobos.common.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.common.metrics.MetricsService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The seam the AI Platform Strategy requires: business services depend on AiHub, never on a
 * concrete provider. Every call carries an AiCallContext (task + user) and walks ONE ordered
 * chain until something answers:
 *
 *   1. the user's own cloud models for this task, best first, then progressively lower ones
 *      (only providers the user added; empty if they have none or switched cloud use off);
 *   2. the local provider, then - if the operator configured one - its fallback.
 *
 * Each attempt is timed, counted and token-metered. A provider-wide failure (bad key, quota,
 * unreachable) skips that provider's remaining models. Pinned tasks (EMBEDDING) never see the
 * user's cloud providers and never fall back - see AiTaskType.EMBEDDING for why.
 */
@Component
@Slf4j
public class AiHub {

    private final Map<String, AiProvider> providersByName;
    private final AiRoutingProperties routingProperties;
    private final MetricsService metricsService;
    private final UserProviderChain userProviders;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private AiExecutionStatus executionStatus;

    @Value("${jobos.ai.default-provider:ollama}")
    private String defaultProviderName;

    @Value("${jobos.ai.extraction.local-fallback-enabled:true}")
    private boolean extractionLocalFallbackEnabled = true;

    @Value("${jobos.ai.embeddings.enabled:true}")
    private boolean embeddingsEnabled = true;

    public AiHub(List<AiProvider> providers, AiRoutingProperties routingProperties,
                 MetricsService metricsService, UserProviderChain userProviders) {
        this.providersByName = providers.stream()
                .collect(Collectors.toMap(AiProvider::getName, p -> p));
        this.routingProperties = routingProperties;
        this.metricsService = metricsService;
        this.userProviders = userProviders;
    }

    public String chat(AiCallContext ctx, String systemPrompt, List<Map<String, String>> conversationHistory) {
        return execute(ctx, AiCapability.CHAT, provider -> provider.chat(systemPrompt, conversationHistory));
    }

    public JsonNode generateJson(AiCallContext ctx, String systemPrompt, String userPrompt) {
        return execute(ctx, AiCapability.JSON_GENERATION, provider -> provider.generateJson(systemPrompt, userPrompt));
    }

    /** A malformed structured response is a failed attempt, not a successful provider result. */
    public JsonNode generateJsonValidated(AiCallContext ctx, String systemPrompt, String userPrompt,
                                          java.util.function.Predicate<JsonNode> validator) {
        return generateJsonValidated(ctx, systemPrompt, userPrompt, validator, (provider, fallback) -> {});
    }

    /** Reports provider attempts so long-running tasks can expose real fallback progress. */
    public JsonNode generateJsonValidated(AiCallContext ctx, String systemPrompt, String userPrompt,
                                          java.util.function.Predicate<JsonNode> validator,
                                          BiConsumer<String, Boolean> onProviderAttempt) {
        return execute(ctx, AiCapability.JSON_GENERATION, provider -> {
            AiResult<JsonNode> result = provider.generateJson(systemPrompt, userPrompt);
            if (result == null || !validator.test(result.value())) {
                throw new AiProvider.AiProviderException("Provider returned invalid structured extraction data");
            }
            return result;
        }, onProviderAttempt);
    }

    public float[] embed(AiCallContext ctx, String text) {
        if (!embeddingsEnabled) {
            throw new AiProvider.AiProviderException("Semantic embeddings are disabled by configuration");
        }
        return execute(ctx, AiCapability.EMBEDDING, provider -> provider.embed(text));
    }

    /**
     * Tries each link in order and returns the first success. If every link fails, the LAST
     * failure is thrown with every earlier one attached as suppressed, so none is lost.
     */
    private <T> T execute(AiCallContext ctx, AiCapability capability, Function<AiProvider, AiResult<T>> call) {
        return execute(ctx, capability, call, (provider, fallback) -> {});
    }

    private <T> T execute(AiCallContext ctx, AiCapability capability, Function<AiProvider, AiResult<T>> call,
                          BiConsumer<String, Boolean> onProviderAttempt) {
        AiTaskType task = ctx.task();
        UserProviderChain.Policy policy = task.isPinnedToDefaultProvider() ? new UserProviderChain.Policy("LOCAL_ONLY",null) : userProviders.policy(ctx);
        if(policy==null)policy=UserProviderChain.Policy.AUTO;
        java.util.UUID executionId=java.util.UUID.randomUUID();
        if(executionStatus!=null)try{executionStatus.begin(ctx,executionId,policy.mode());}catch(RuntimeException e){log.warn("AI status could not be saved");}
        List<AiProvider> chain = new ArrayList<>(policy.localOnly()?List.of():userCandidates(ctx, capability));
        int userCandidateCount = chain.size();
        boolean extraction = task == AiTaskType.RESUME_EXTRACTION || task == AiTaskType.ATS_KEYWORD_EXTRACTION;
        if (!policy.strictCloud() && (policy.localOnly() || !extraction || extractionLocalFallbackEnabled)) {
            if(policy.localOnly() && providersByName.get(defaultProviderName) instanceof OllamaProvider ollama){
                chain.add(capability==AiCapability.EMBEDDING?ollama:ollama.forChatModel(policy.model()));
            }else if(policy.localOnly()){
                AiProvider primary=resolvePrimary(task,capability);if(primary!=null)chain.add(primary);
            }else chain.addAll(systemCandidates(task, capability));
        }
        if (chain.isEmpty()) {
            trace(ctx,executionId,null,policy.model(),"FAILED",0,"NO_ELIGIBLE_MODEL");
            throw new AiProvider.AiProviderException("No eligible model for "+task+". Review its provider, model and cloud settings; pinned tasks do not switch providers.");
        }

        RuntimeException failure = null;
        List<RuntimeException> earlier = new ArrayList<>();
        Set<String> abandoned = new HashSet<>();
        for (int index = 0; index < chain.size(); index++) {
            AiProvider link = chain.get(index);
            if (abandoned.contains(link.getName())) {
                continue;
            }
            try {
                onProviderAttempt.accept(link.getName(), index > 0 && index >= userCandidateCount);
            } catch (RuntimeException observerFailure) {
                log.warn("AI provider progress observer failed ({})", observerFailure.getClass().getSimpleName());
            }
            String actualModel = link instanceof com.jobos.aiprovider.adapter.BoundCloudProvider cloud ? cloud.getModel()
                    : link instanceof OllamaProvider ollama ? ollama.modelFor(capability) : link.getName();
            trace(ctx,executionId,link.getName(),actualModel,"RUNNING",index+1,null);
            try {
                T value=invoke(link, task, call);
                trace(ctx,executionId,link.getName(),actualModel,"SUCCEEDED",index+1,null);
                return value;
            } catch (RuntimeException e) {
                if (failure != null) {
                    earlier.add(failure);
                }
                failure = e;
                if (e instanceof AiProvider.AiProviderException pe && pe.isProviderWide()) {
                    abandoned.add(link.getName());
                }
                String model = link instanceof com.jobos.aiprovider.adapter.BoundCloudProvider cloud
                        ? cloud.getModel() : "configured-local";
                String reason = e instanceof com.jobos.aiprovider.adapter.CloudProviderException cloud
                        ? cloud.getKind().name() : e.getClass().getSimpleName();
                trace(ctx,executionId,link.getName(),actualModel,"FAILED",index+1,reason);
                log.warn("AI provider '{}' model '{}' failed for task {} ({})", link.getName(), model, task, reason);
            }
        }
        earlier.forEach(failure::addSuppressed);
        throw failure;
    }

    private void trace(AiCallContext ctx,java.util.UUID id,String provider,String model,String state,int attempt,String reason){
        if(executionStatus!=null)try{executionStatus.update(ctx,id,provider,model,state,attempt,reason);}catch(RuntimeException e){log.warn("AI status could not be saved");}
    }

    private <T> T invoke(AiProvider provider, AiTaskType task, Function<AiProvider, AiResult<T>> call) {
        var timer = metricsService.startTimer();
        try {
            AiResult<T> result = call.apply(provider);
            metricsService.recordAiCall(provider.getName(), task.name(), true);
            AiUsage usage = result.usage();
            if (usage != null && usage.totalTokens() > 0) {
                metricsService.recordAiTokens(provider.getName(), task.name(),
                        usage.promptTokens(), usage.completionTokens());
            }
            return result.value();
        } catch (RuntimeException e) {
            metricsService.recordAiCall(provider.getName(), task.name(), false);
            throw e;
        } finally {
            metricsService.stopTimer(timer, "jobos.ai.call.duration");
        }
    }

    /** The user's own cloud models. A problem building that chain never breaks the call: local still answers. */
    private List<AiProvider> userCandidates(AiCallContext ctx, AiCapability capability) {
        if (ctx.task().isPinnedToDefaultProvider() || capability == AiCapability.EMBEDDING) {
            return List.of();
        }
        try {
            return userProviders.candidatesFor(ctx, capability);
        } catch (RuntimeException e) {
            log.warn("Could not build the cloud provider chain for task {} - using the local provider only ({})",
                    ctx.task(), e.getClass().getSimpleName());
            return List.of();
        }
    }

    /** The local provider (honouring operator routing), then its configured fallback if any. */
    private List<AiProvider> systemCandidates(AiTaskType task, AiCapability capability) {
        AiProvider primary = resolvePrimary(task, capability);
        if (primary == null) {
            return List.of();
        }
        AiProvider fallback = resolveFallback(task, capability, primary);
        return fallback == null ? List.of(primary) : List.of(primary, fallback);
    }

    /** @return the provider for a task, or null if none registered supports the capability */
    private AiProvider resolvePrimary(AiTaskType task, AiCapability requiredCapability) {
        String providerName = task.isPinnedToDefaultProvider()
                ? defaultProviderName
                : routingProperties.resolveProviderName(task, defaultProviderName);
        AiProvider provider = providersByName.get(providerName);

        if (provider == null) {
            log.warn("Configured AI provider '{}' for task {} not found - falling back to default '{}'",
                    providerName, task, defaultProviderName);
            provider = providersByName.get(defaultProviderName);
        }
        return provider != null && provider.getCapabilities().contains(requiredCapability) ? provider : null;
    }

    /** @return a usable operator-configured fallback for this task, or null if none is configured/eligible */
    private AiProvider resolveFallback(AiTaskType task, AiCapability capability, AiProvider primary) {
        if (task.isPinnedToDefaultProvider()) {
            return null;
        }
        String fallbackName = routingProperties.resolveFallbackProviderName(task);
        if (fallbackName == null || fallbackName.equals(primary.getName())) {
            return null;
        }
        AiProvider fallback = providersByName.get(fallbackName);
        if (fallback == null || !fallback.getCapabilities().contains(capability)) {
            log.warn("Fallback provider '{}' for task {} is unregistered or lacks {} - not retrying",
                    fallbackName, task, capability);
            return null;
        }
        return fallback;
    }
}
