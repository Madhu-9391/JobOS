package com.jobos.aiprovider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.aiprovider.dto.CreateProviderRequest;
import com.jobos.aiprovider.dto.RoutingResponse;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.aiprovider.entity.UserAiProvider;
import com.jobos.aiprovider.entity.UserAiProvider.TestStatus;
import com.jobos.aiprovider.service.UserAiProviderService;
import com.jobos.aiprovider.testsupport.InMemoryAiStore;
import com.jobos.common.ai.AiTaskType;
import com.jobos.common.exception.AuthException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Per-task pins and test-result recording, against in-memory repositories. */
class ProviderManagementTest {

    private static final String KEY = "sk-live-abcdef1234567890";

    private final InMemoryAiStore store = new InMemoryAiStore();
    private final UserAiProviderService service = store.service(InMemoryAiStore.newCipher(), new ObjectMapper());

    private UUID add(ProviderType type) {
        return service.create(store.userId, new CreateProviderRequest(type, KEY, null, true)).id();
    }

    private RoutingResponse pinFor(AiTaskType task) {
        return service.listPins(store.userId).stream().filter(r -> r.task() == task).findFirst().orElseThrow();
    }

    @Test
    void theListCoversEveryRoutableTaskAndNeverTheEmbeddingTask() {
        List<RoutingResponse> pins = service.listPins(store.userId);

        long routable = java.util.Arrays.stream(AiTaskType.values()).filter(t -> !t.isPinnedToDefaultProvider()).count();
        assertEquals(routable, (long) pins.size());
        assertTrue(pins.stream().noneMatch(r -> r.task() == AiTaskType.EMBEDDING));
        assertTrue(pins.stream().allMatch(r -> r.providerId() == null && r.providerType() == null));
    }

    @Test
    void aPinShowsUpInTheListAndASecondPinReplacesTheFirst() {
        UUID openai = add(ProviderType.OPENAI);
        UUID anthropic = add(ProviderType.ANTHROPIC);

        service.setPin(store.userId, AiTaskType.COVER_LETTER, openai);
        assertEquals(ProviderType.OPENAI, pinFor(AiTaskType.COVER_LETTER).providerType());

        service.setPin(store.userId, AiTaskType.COVER_LETTER, anthropic);
        assertEquals(ProviderType.ANTHROPIC, pinFor(AiTaskType.COVER_LETTER).providerType());
        assertEquals(1, store.pins.size());   // updated in place, not duplicated
        assertNull(pinFor(AiTaskType.RESUME_TAILORING).providerId());
    }

    @Test
    void clearingAPinRestoresTheAutomaticChain() {
        UUID openai = add(ProviderType.OPENAI);
        service.setPin(store.userId, AiTaskType.CAREER_COACH, openai);

        RoutingResponse cleared = service.setPin(store.userId, AiTaskType.CAREER_COACH, null);

        assertNull(cleared.providerId());
        assertEquals(0, store.pins.size());
        assertNull(pinFor(AiTaskType.CAREER_COACH).providerId());
    }

    @Test
    void theEmbeddingTaskCannotBePinnedBecauseItAlwaysRunsLocally() {
        UUID openai = add(ProviderType.OPENAI);

        AuthException ex = assertThrows(AuthException.class, () -> service.setPin(store.userId, AiTaskType.EMBEDDING, openai));

        assertEquals("TASK_NOT_ROUTABLE", ex.getErrorCode());
        assertEquals(0, store.pins.size());
    }

    @Test
    void anotherUsersProviderCannotBePinned() {
        add(ProviderType.OPENAI);

        AuthException ex = assertThrows(AuthException.class,
                () -> service.setPin(store.userId, AiTaskType.COVER_LETTER, UUID.randomUUID()));

        assertEquals("PROVIDER_NOT_FOUND", ex.getErrorCode());
        assertEquals(0, store.pins.size());
    }

    @Test
    void pinChangesAreAuditedByWhatChangedAndNeverWithAKey() {
        UUID openai = add(ProviderType.OPENAI);
        service.setPin(store.userId, AiTaskType.COVER_LETTER, openai);
        service.setPin(store.userId, AiTaskType.COVER_LETTER, null);

        assertTrue(store.audit.stream().anyMatch(e -> e.startsWith("AI_ROUTING_PINNED") && e.contains("COVER_LETTER") && e.contains("OPENAI")));
        assertTrue(store.audit.stream().anyMatch(e -> e.startsWith("AI_ROUTING_CLEARED") && e.contains("COVER_LETTER")));
        assertTrue(store.audit.stream().noneMatch(e -> e.contains(KEY)));
    }

    @Test
    void exactModelIsPersistedPerTaskAndResetClearsIt() {
        UUID openai = add(ProviderType.OPENAI);
        service.setPin(store.userId, AiTaskType.RESUME_EXTRACTION, openai, "gpt-5-mini");
        service.setPin(store.userId, AiTaskType.CAREER_ORCHESTRATION, openai, "gpt-5-nano");
        assertEquals("gpt-5-mini", pinFor(AiTaskType.RESUME_EXTRACTION).modelId());
        assertEquals("gpt-5-nano", pinFor(AiTaskType.CAREER_ORCHESTRATION).modelId());
        assertNull(pinFor(AiTaskType.RESUME_TAILORING).modelId());
        service.setPin(store.userId, AiTaskType.RESUME_EXTRACTION, null, null);
        assertNull(pinFor(AiTaskType.RESUME_EXTRACTION).modelId());
        assertEquals("gpt-5-nano", pinFor(AiTaskType.CAREER_ORCHESTRATION).modelId());
    }

    @Test
    void modelWithoutProviderAndInvalidModelAreRejected() {
        UUID openai = add(ProviderType.OPENAI);
        assertEquals("MODEL_PROVIDER_REQUIRED", assertThrows(AuthException.class,
                () -> service.setPin(store.userId, AiTaskType.COVER_LETTER, null, "gpt-5")).getErrorCode());
        assertEquals("INVALID_MODEL", assertThrows(AuthException.class,
                () -> service.setPin(store.userId, AiTaskType.COVER_LETTER, openai, "bad model")).getErrorCode());
        assertEquals("PROVIDER_NOT_FOUND", assertThrows(AuthException.class,
                () -> service.setPin(store.userId, AiTaskType.COVER_LETTER, UUID.randomUUID(), "gpt-5")).getErrorCode());
        assertTrue(store.pins.isEmpty());
    }

    @Test
    void aTestResultIsStoredWithATimeAndAudited() {
        UUID id = add(ProviderType.GEMINI);

        service.recordTestResult(store.userId, id, TestStatus.FAILED);

        UserAiProvider stored = store.providers.get(0);
        assertEquals(TestStatus.FAILED, stored.getLastTestStatus());
        assertNotNull(stored.getLastTestedAt());
        assertTrue(store.audit.stream().anyMatch(e -> e.startsWith("AI_PROVIDER_TESTED") && e.contains("FAILED")));
    }

    @Test
    void testResultsAndLookupsAreScopedToTheOwner() {
        UUID id = add(ProviderType.GEMINI);
        UUID stranger = UUID.randomUUID();

        assertEquals("PROVIDER_NOT_FOUND", assertThrows(AuthException.class,
                () -> service.recordTestResult(stranger, id, TestStatus.OK)).getErrorCode());
        assertEquals("PROVIDER_NOT_FOUND", assertThrows(AuthException.class,
                () -> service.getOwned(stranger, id)).getErrorCode());
        assertEquals(id, service.getOwned(store.userId, id).getId());
    }
}
