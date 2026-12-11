package com.jobos.aiprovider.catalog;

import com.jobos.aiprovider.config.AiCatalogProperties;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.common.ai.AiTaskType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import static com.jobos.aiprovider.entity.ProviderType.*;

/**
 * Decides which cloud model is best for which task, from only the providers a user has.
 *
 * Two inputs, both plain data: each provider's ladder of models by tier, and for each task the
 * tier it should START at plus a provider preference order. {@link #rank} turns that into an
 * ordered list, best first: the preferred tier across the available providers, then the next
 * tier down, and so on - which is exactly the order to try on failure.
 *
 * HONEST CAVEAT: which provider/tier suits which task is a judgement, not a benchmark result,
 * and model ids change. Both are meant to be tuned (jobos.ai.catalog.*), and the default model
 * ids have not been verified against the live providers from this build environment. A wrong id
 * degrades gracefully - the call fails fast and the chain moves to the next model - but verify
 * them before relying on them.
 */
@Component
public class ModelCatalog {

    /** One model worth trying, in the position the ranking put it. */
    public record Candidate(ProviderType provider, ModelTier tier, String model) {
    }

    private record TaskRule(ModelTier tier, List<ProviderType> providers) {
    }

    private static final Pattern MODEL_ID = Pattern.compile("[A-Za-z0-9._:/-]{1,100}");
    private static final int MAX_ALLOWED_ATTEMPTS = 10;

    // Preference orders. Writing-heavy work first to the providers whose output reads best and follows
    // "never invent facts" instructions most reliably; extraction to the ones strongest at structure;
    // light work to the cheap fast ones. The long tail (DeepSeek, Together, Groq, OpenRouter) follows.
    private static final List<ProviderType> WRITING = List.of(ANTHROPIC, OPENAI, GEMINI, DEEPSEEK, TOGETHER, GROQ, OPENROUTER);
    private static final List<ProviderType> REASONING = List.of(OPENAI, ANTHROPIC, GEMINI, DEEPSEEK, TOGETHER, GROQ, OPENROUTER);
    private static final List<ProviderType> EXTRACTION = List.of(OPENAI, GEMINI, ANTHROPIC, DEEPSEEK, TOGETHER, GROQ, OPENROUTER);
    private static final List<ProviderType> LIGHT = List.of(GEMINI, OPENAI, ANTHROPIC, GROQ, DEEPSEEK, TOGETHER, OPENROUTER);
    private static final List<ProviderType> DRAFTING = List.of(OPENAI, GEMINI, ANTHROPIC, GROQ, DEEPSEEK, TOGETHER, OPENROUTER);

    private final Map<ProviderType, Map<ModelTier, String>> models;
    private final Map<AiTaskType, TaskRule> rules;
    private final int maxCloudAttempts;

    public ModelCatalog(AiCatalogProperties properties) {
        this.models = defaultModels();
        properties.getModels().forEach((providerKey, tiers) -> {
            ProviderType provider = parse(ProviderType.class, providerKey, "provider");
            tiers.forEach((tierKey, model) -> {
                ModelTier tier = parse(ModelTier.class, tierKey, "tier");
                if (model == null || !MODEL_ID.matcher(model.trim()).matches()) {
                    throw new IllegalStateException("jobos.ai.catalog.models." + providerKey + "." + tierKey
                            + " is not a valid model id");
                }
                models.computeIfAbsent(provider, p -> new EnumMap<>(ModelTier.class)).put(tier, model.trim());
            });
        });

        this.rules = defaultRules();
        properties.getTasks().forEach((taskKey, rule) -> {
            AiTaskType task = parse(AiTaskType.class, taskKey, "task");
            if (task.isPinnedToDefaultProvider()) {
                throw new IllegalStateException("jobos.ai.catalog.tasks." + taskKey
                        + ": this task is pinned to the local model and cannot use cloud providers");
            }
            TaskRule current = rules.get(task);
            ModelTier tier = rule.getTier() == null || rule.getTier().isBlank()
                    ? current.tier() : parse(ModelTier.class, rule.getTier(), "tier");
            List<ProviderType> providers = rule.getProviders().isEmpty()
                    ? current.providers()
                    : rule.getProviders().stream().map(p -> parse(ProviderType.class, p, "provider")).distinct().toList();
            rules.put(task, new TaskRule(tier, providers));
        });

        int max = properties.getMaxCloudAttempts();
        if (max < 1 || max > MAX_ALLOWED_ATTEMPTS) {
            throw new IllegalStateException("jobos.ai.catalog.max-cloud-attempts must be between 1 and "
                    + MAX_ALLOWED_ATTEMPTS + " (was " + max + ")");
        }
        this.maxCloudAttempts = max;
    }

    /** Configured suggestions, not a guarantee that the user's API plan can access them. */
    public Map<ProviderType, List<String>> modelOptions() {
        Map<ProviderType, List<String>> result = new EnumMap<>(ProviderType.class);
        for (ProviderType provider : ProviderType.values()) {
            Map<ModelTier, String> ladder = models.getOrDefault(provider, Map.of());
            result.put(provider, Arrays.stream(ModelTier.values()).map(ladder::get)
                    .filter(java.util.Objects::nonNull).distinct().toList());
        }
        return result;
    }

    /** Rank live, eligible model IDs. Stable models and task tier come first, then provider preference.
     * Version and family tier are conservative heuristics, not measured quality or price. */
    public List<Candidate> rankLive(AiTaskType task, Map<ProviderType, List<String>> available) {
        TaskRule rule = rules.get(task);
        if (rule == null) return List.of();
        var ordered = new ArrayList<Candidate>();
        for (ProviderType provider : rule.providers()) {
            for (String model : available.getOrDefault(provider, List.of())) {
                ordered.add(new Candidate(provider, com.jobos.aiprovider.service.LiveModelInventory.tier(model), model));
            }
        }
        ordered.sort(java.util.Comparator
                .comparingInt((Candidate c) -> com.jobos.aiprovider.service.LiveModelInventory.preview(c.model()) ? 1 : 0)
                .thenComparingInt(c -> c.tier().ordinal() >= rule.tier().ordinal()
                        ? c.tier().ordinal() - rule.tier().ordinal()
                        : ModelTier.values().length + rule.tier().ordinal() - c.tier().ordinal())
                .thenComparingInt(c -> rule.providers().indexOf(c.provider()))
                .thenComparing(java.util.Comparator.comparingInt((Candidate c) ->
                        com.jobos.aiprovider.service.LiveModelInventory.version(c.model())).reversed())
                .thenComparing(Candidate::model));
        // Preserve stable/task-tier ordering, but within a tier try each provider's top model
        // before spending the entire fallback budget on one provider.
        List<Candidate> balanced = new ArrayList<>();
        for (boolean preview : List.of(false, true)) {
            List<ModelTier> tiers = new ArrayList<>();
            for (int i = rule.tier().ordinal(); i < ModelTier.values().length; i++) tiers.add(ModelTier.values()[i]);
            for (int i = rule.tier().ordinal() - 1; i >= 0; i--) tiers.add(ModelTier.values()[i]);
            for (ModelTier tier : tiers) {
                List<List<Candidate>> groups = rule.providers().stream().map(provider -> ordered.stream()
                        .filter(c -> c.provider() == provider && c.tier() == tier
                                && com.jobos.aiprovider.service.LiveModelInventory.preview(c.model()) == preview).toList()).toList();
                int depth = groups.stream().mapToInt(List::size).max().orElse(0);
                for (int i = 0; i < depth; i++) {
                    for (var group : groups) if (i < group.size()) balanced.add(group.get(i));
                }
            }
        }
        return balanced;
    }

    public int maxCloudAttempts() {
        return maxCloudAttempts;
    }

    /**
     * @return the models to try for this task, best first, using only {@code available} providers;
     *         empty for pinned tasks (e.g. embeddings) or when none of the providers fits
     */
    public List<Candidate> rank(AiTaskType task, Set<ProviderType> available) {
        TaskRule rule = rules.get(task);
        if (rule == null || available.isEmpty()) {
            return List.of();
        }
        ModelTier[] tiers = ModelTier.values();
        List<Candidate> ranked = new ArrayList<>();
        Set<ProviderType> covered = EnumSet.noneOf(ProviderType.class);

        // The preferred tier across providers, then the next tier down, and so on.
        for (int i = rule.tier().ordinal(); i < tiers.length; i++) {
            for (ProviderType provider : rule.providers()) {
                if (!available.contains(provider)) continue;
                String model = models.getOrDefault(provider, Map.of()).get(tiers[i]);
                if (model != null) {
                    ranked.add(new Candidate(provider, tiers[i], model));
                    covered.add(provider);
                }
            }
        }
        // A provider with nothing at or below the preferred tier (a light task, and a provider that
        // only offers a balanced model) is still the user's provider: use its closest higher tier
        // rather than silently ignoring it.
        for (ProviderType provider : rule.providers()) {
            if (!available.contains(provider) || covered.contains(provider)) continue;
            for (int i = rule.tier().ordinal() - 1; i >= 0; i--) {
                String model = models.getOrDefault(provider, Map.of()).get(tiers[i]);
                if (model != null) {
                    ranked.add(new Candidate(provider, tiers[i], model));
                    break;
                }
            }
        }
        return ranked;
    }

    /** The cheapest model this provider offers - what a connection test should spend tokens on. */
    public Optional<String> cheapestModel(ProviderType provider) {
        Map<ModelTier, String> ladder = models.getOrDefault(provider, Map.of());
        ModelTier[] tiers = ModelTier.values();
        for (int i = tiers.length - 1; i >= 0; i--) {
            String model = ladder.get(tiers[i]);
            if (model != null) {
                return Optional.of(model);
            }
        }
        return Optional.empty();
    }

    private static Map<ProviderType, Map<ModelTier, String>> defaultModels() {
        Map<ProviderType, Map<ModelTier, String>> m = new EnumMap<>(ProviderType.class);
        m.put(OPENAI, ladder("gpt-5", "gpt-5-mini", "gpt-5-nano"));
        m.put(ANTHROPIC, ladder("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-4-5-20251001"));
        m.put(GEMINI, ladder("gemini-2.5-pro", "gemini-2.5-flash", "gemini-2.5-flash-lite"));
        m.put(GROQ, ladder(null, "llama-3.3-70b-versatile", "llama-3.1-8b-instant"));
        m.put(DEEPSEEK, ladder(null, "deepseek-chat", null));
        m.put(TOGETHER, ladder(null, "meta-llama/Llama-3.3-70B-Instruct-Turbo", "meta-llama/Llama-3.1-8B-Instruct-Turbo"));
        m.put(OPENROUTER, ladder(null, "openrouter/auto", null));
        return m;
    }

    private static Map<ModelTier, String> ladder(String flagship, String balanced, String fast) {
        Map<ModelTier, String> tiers = new EnumMap<>(ModelTier.class);
        if (flagship != null) tiers.put(ModelTier.FLAGSHIP, flagship);
        if (balanced != null) tiers.put(ModelTier.BALANCED, balanced);
        if (fast != null) tiers.put(ModelTier.FAST, fast);
        return tiers;
    }

    private static Map<AiTaskType, TaskRule> defaultRules() {
        Map<AiTaskType, TaskRule> r = new EnumMap<>(AiTaskType.class);
        // Output the user sends to an employer: strongest writing, start at the top.
        r.put(AiTaskType.RESUME_TAILORING, new TaskRule(ModelTier.FLAGSHIP, WRITING));
        r.put(AiTaskType.COVER_LETTER, new TaskRule(ModelTier.FLAGSHIP, WRITING));
        // Shorter or conversational writing: a balanced model is plenty.
        r.put(AiTaskType.REFERRAL_DRAFT, new TaskRule(ModelTier.BALANCED, WRITING));
        r.put(AiTaskType.CAREER_COACH, new TaskRule(ModelTier.BALANCED, WRITING));
        r.put(AiTaskType.INTERVIEW_PREP, new TaskRule(ModelTier.BALANCED, REASONING));
        // Structured extraction: accuracy matters, depth of prose does not.
        r.put(AiTaskType.RESUME_EXTRACTION, new TaskRule(ModelTier.BALANCED, EXTRACTION));
        // Light and frequent: a fast model, so a user is not charged flagship prices for it.
        r.put(AiTaskType.ATS_KEYWORD_EXTRACTION, new TaskRule(ModelTier.FAST, LIGHT));
        r.put(AiTaskType.ATS_CONTEXTUAL_SCORING, new TaskRule(ModelTier.BALANCED, REASONING));
        r.put(AiTaskType.APPLICATION_FORM_ANSWER, new TaskRule(ModelTier.FAST, DRAFTING));
        r.put(AiTaskType.FOLLOWUP_DRAFT, new TaskRule(ModelTier.FAST, DRAFTING));
        r.put(AiTaskType.CAREER_ORCHESTRATION, new TaskRule(ModelTier.BALANCED, REASONING));
        return r;
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, String what) {
        try {
            return Enum.valueOf(type, value.trim().toUpperCase());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new IllegalStateException("jobos.ai.catalog: unknown " + what + " '" + value
                    + "' (expected one of " + Arrays.toString(type.getEnumConstants()) + ")");
        }
    }
}
