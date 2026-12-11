package com.jobos.aiprovider.catalog;

import com.jobos.aiprovider.catalog.ModelCatalog.Candidate;
import com.jobos.aiprovider.config.AiCatalogProperties;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.common.ai.AiTaskType;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static com.jobos.aiprovider.catalog.ModelTier.*;
import static com.jobos.aiprovider.entity.ProviderType.*;
import static org.junit.jupiter.api.Assertions.*;

class ModelCatalogTest {

    private static final Set<ProviderType> MAJOR_THREE = EnumSet.of(OPENAI, ANTHROPIC, GEMINI);

    private static ModelCatalog catalog() {
        return new ModelCatalog(new AiCatalogProperties());
    }

    private static List<ProviderType> providers(List<Candidate> ranked) {
        return ranked.stream().map(Candidate::provider).toList();
    }

    private static List<ModelTier> tiers(List<Candidate> ranked) {
        return ranked.stream().map(Candidate::tier).toList();
    }

    @Test
    void withAllThreeMajorProvidersTheBestModelComesFirstAndLowerOnesFollow() {
        List<Candidate> ranked = catalog().rank(AiTaskType.RESUME_TAILORING, MAJOR_THREE);

        // The flagship tier across providers in preference order, then balanced, then fast.
        assertEquals(List.of(ANTHROPIC, OPENAI, GEMINI, ANTHROPIC, OPENAI, GEMINI, ANTHROPIC, OPENAI, GEMINI), providers(ranked));
        assertEquals(List.of(FLAGSHIP, FLAGSHIP, FLAGSHIP, BALANCED, BALANCED, BALANCED, FAST, FAST, FAST), tiers(ranked));
        assertEquals("claude-opus-5-5", ranked.get(0).model());
        assertEquals("gpt-5", ranked.get(1).model());
        assertEquals("gemini-2.5-pro", ranked.get(2).model());
    }

    @Test
    void onlyTheProvidedProvidersAreUsed() {
        List<Candidate> ranked = catalog().rank(AiTaskType.RESUME_TAILORING, EnumSet.of(OPENAI));

        assertEquals(List.of(OPENAI, OPENAI, OPENAI), providers(ranked));
        assertEquals(List.of(FLAGSHIP, BALANCED, FAST), tiers(ranked));
        assertEquals(List.of("gpt-5", "gpt-5-mini", "gpt-5-nano"), ranked.stream().map(Candidate::model).toList());
    }

    @Test
    void aProviderWithNoFlagshipStartsAtItsBestAvailableTier() {
        List<Candidate> ranked = catalog().rank(AiTaskType.RESUME_TAILORING, EnumSet.of(GROQ));

        assertEquals(List.of(BALANCED, FAST), tiers(ranked));
        assertEquals(List.of("llama-3.3-70b-versatile", "llama-3.1-8b-instant"), ranked.stream().map(Candidate::model).toList());
    }

    @Test
    void aProviderOfferingNothingAtOrBelowThePreferredTierIsStillUsed() {
        // ATS keyword extraction wants a FAST model; DeepSeek and OpenRouter only have a balanced one.
        List<Candidate> deepseek = catalog().rank(AiTaskType.ATS_KEYWORD_EXTRACTION, EnumSet.of(DEEPSEEK));
        assertEquals(List.of(BALANCED), tiers(deepseek));
        assertEquals("deepseek-chat", deepseek.get(0).model());

        List<Candidate> openrouter = catalog().rank(AiTaskType.ATS_KEYWORD_EXTRACTION, EnumSet.of(OPENROUTER));
        assertEquals("openrouter/auto", openrouter.get(0).model());
    }

    @Test
    void lightTasksStartLowAndNeverReachForAFlagship() {
        List<Candidate> ranked = catalog().rank(AiTaskType.ATS_KEYWORD_EXTRACTION, MAJOR_THREE);

        assertEquals(List.of(GEMINI, OPENAI, ANTHROPIC), providers(ranked));
        assertEquals(List.of(FAST, FAST, FAST), tiers(ranked));
        assertEquals(List.of("gemini-2.5-flash-lite", "gpt-5-nano", "claude-haiku-4-5-20251001"),
                ranked.stream().map(Candidate::model).toList());
    }

    @Test
    void contextualAtsScoringUsesBalancedReasoningModels() {
        List<Candidate> ranked = catalog().rank(AiTaskType.ATS_CONTEXTUAL_SCORING, MAJOR_THREE);

        assertEquals(List.of(OPENAI, ANTHROPIC, GEMINI, OPENAI, ANTHROPIC, GEMINI), providers(ranked));
        assertEquals(List.of(BALANCED, BALANCED, BALANCED, FAST, FAST, FAST), tiers(ranked));
    }

    @Test
    void differentTasksPreferDifferentProvidersAndTiers() {
        Candidate writing = catalog().rank(AiTaskType.COVER_LETTER, MAJOR_THREE).get(0);
        Candidate coaching = catalog().rank(AiTaskType.INTERVIEW_PREP, MAJOR_THREE).get(0);
        Candidate extraction = catalog().rank(AiTaskType.RESUME_EXTRACTION, MAJOR_THREE).get(0);

        assertEquals(ANTHROPIC, writing.provider());
        assertEquals(FLAGSHIP, writing.tier());
        assertEquals(OPENAI, coaching.provider());
        assertEquals(BALANCED, coaching.tier());
        assertEquals(OPENAI, extraction.provider());
        assertEquals(BALANCED, extraction.tier());
    }

    @Test
    void everyProviderHasACheapestModelForConnectionTests() {
        assertEquals("gpt-5-nano", catalog().cheapestModel(OPENAI).orElseThrow());
        assertEquals("claude-haiku-4-5-20251001", catalog().cheapestModel(ANTHROPIC).orElseThrow());
        assertEquals("gemini-2.5-flash-lite", catalog().cheapestModel(GEMINI).orElseThrow());
        assertEquals("llama-3.1-8b-instant", catalog().cheapestModel(GROQ).orElseThrow());
        assertEquals("deepseek-chat", catalog().cheapestModel(DEEPSEEK).orElseThrow());
        assertEquals("openrouter/auto", catalog().cheapestModel(OPENROUTER).orElseThrow());
        for (ProviderType type : ProviderType.values()) {
            assertTrue(catalog().cheapestModel(type).isPresent());
        }
    }

    @Test
    void embeddingHasNoCloudCandidatesBecauseItIsPinnedToTheLocalModel() {
        assertTrue(catalog().rank(AiTaskType.EMBEDDING, EnumSet.allOf(ProviderType.class)).isEmpty());
    }

    @Test
    void nothingAvailableMeansNothingToTry() {
        assertTrue(catalog().rank(AiTaskType.RESUME_TAILORING, EnumSet.noneOf(ProviderType.class)).isEmpty());
    }

    @Test
    void everyUnpinnedTaskHasARuleAndEveryProviderCanServeIt() {
        for (AiTaskType task : AiTaskType.values()) {
            if (task.isPinnedToDefaultProvider()) continue;
            List<Candidate> ranked = catalog().rank(task, EnumSet.allOf(ProviderType.class));
            assertFalse(ranked.isEmpty());
            assertEquals(EnumSet.allOf(ProviderType.class), new HashSet<>(providers(ranked)));
        }
    }

    @Test
    void operatorOverridesMergeOverTheDefaults() {
        AiCatalogProperties props = new AiCatalogProperties();
        props.getModels().put("openai", Map.of("flagship", "my-flagship"));
        AiCatalogProperties.TaskRule rule = new AiCatalogProperties.TaskRule();
        rule.setTier("balanced");
        rule.setProviders(List.of("gemini", "openai"));
        props.getTasks().put("resume_tailoring", rule);
        props.setMaxCloudAttempts(2);
        ModelCatalog custom = new ModelCatalog(props);

        List<Candidate> ranked = custom.rank(AiTaskType.RESUME_TAILORING, MAJOR_THREE);
        assertEquals(List.of(GEMINI, OPENAI, GEMINI, OPENAI), providers(ranked));   // Anthropic not in this task's list
        assertEquals(List.of(BALANCED, BALANCED, FAST, FAST), tiers(ranked));
        assertEquals(2, custom.maxCloudAttempts());
        // The model override merged in without wiping OpenAI's other tiers.
        assertTrue(custom.rank(AiTaskType.COVER_LETTER, MAJOR_THREE).stream().anyMatch(c -> c.model().equals("my-flagship")));
        assertTrue(custom.rank(AiTaskType.COVER_LETTER, MAJOR_THREE).stream().anyMatch(c -> c.model().equals("gpt-5-mini")));
        // A task nobody overrode is unchanged.
        assertEquals(catalog().rank(AiTaskType.CAREER_COACH, MAJOR_THREE), custom.rank(AiTaskType.CAREER_COACH, MAJOR_THREE));
    }

    private static void assertStartupFailure(Consumer<AiCatalogProperties> mutate) {
        AiCatalogProperties props = new AiCatalogProperties();
        mutate.accept(props);
        assertThrows(IllegalStateException.class, () -> new ModelCatalog(props));
    }

    @Test
    void aTypoInOperatorConfigFailsLoudlyAtStartupInsteadOfBeingIgnored() {
        assertStartupFailure(p -> p.getModels().put("opeani", Map.of("flagship", "x")));
        assertStartupFailure(p -> p.getModels().put("openai", Map.of("gold", "x")));
        assertStartupFailure(p -> p.getModels().put("openai", Map.of("flagship", "not a model id")));
        assertStartupFailure(p -> p.setMaxCloudAttempts(0));
        assertStartupFailure(p -> p.setMaxCloudAttempts(11));
        assertStartupFailure(p -> p.getTasks().put("resume_tailor", new AiCatalogProperties.TaskRule()));
        assertStartupFailure(p -> p.getTasks().put("embedding", new AiCatalogProperties.TaskRule()));
        assertStartupFailure(p -> {
            AiCatalogProperties.TaskRule badTier = new AiCatalogProperties.TaskRule();
            badTier.setTier("gold");
            p.getTasks().put("cover_letter", badTier);
        });
        assertStartupFailure(p -> {
            AiCatalogProperties.TaskRule badProvider = new AiCatalogProperties.TaskRule();
            badProvider.setProviders(List.of("openai", "gemni"));
            p.getTasks().put("cover_letter", badProvider);
        });
    }
}
