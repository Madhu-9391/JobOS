package com.jobos.aiprovider;

import com.jobos.aiprovider.controller.AiProviderController;
import com.jobos.aiprovider.dto.CloudSettingsResponse;
import com.jobos.aiprovider.dto.CreateProviderRequest;
import com.jobos.aiprovider.dto.ProviderResponse;
import com.jobos.aiprovider.dto.RoutingResponse;
import com.jobos.aiprovider.dto.SetPinRequest;
import com.jobos.aiprovider.dto.TestResultResponse;
import com.jobos.aiprovider.dto.UpdateCloudSettingsRequest;
import com.jobos.aiprovider.dto.UpdateProviderRequest;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.aiprovider.entity.UserAiProvider.TestStatus;
import com.jobos.aiprovider.service.ProviderConnectionTester;
import com.jobos.aiprovider.service.UserAiProviderService;
import com.jobos.common.ai.AiTaskType;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The controller is a thin shell, so what matters here is the part that is easy to get wrong
 * and dangerous if you do: the user comes from the authenticated principal and nowhere else, and
 * each endpoint answers with the right status.
 */
class AiProviderControllerTest {

    private final UUID me = UUID.randomUUID();
    private final UUID someoneElse = UUID.randomUUID();
    private final Authentication authentication = new UsernamePasswordAuthenticationToken(me, null);

    private static ProviderResponse response(ProviderType type) {
        return new ProviderResponse(UUID.randomUUID(), type, "cdef", null, true, Instant.now(), null, null, Instant.now());
    }

    static class RecordingService extends UserAiProviderService {
        final List<String> calls = new ArrayList<>();
        boolean cloud = false;

        RecordingService() {
            super(null, null, null, null, null);
        }

        @Override public List<ProviderResponse> list(UUID userId) { calls.add("list:" + userId); return List.of(); }
        @Override public ProviderResponse create(UUID userId, CreateProviderRequest r) { calls.add("create:" + userId); return response(r.providerType()); }
        @Override public ProviderResponse update(UUID userId, UUID id, UpdateProviderRequest r) { calls.add("update:" + userId); return response(ProviderType.OPENAI); }
        @Override public void delete(UUID userId, UUID id) { calls.add("delete:" + userId); }
        @Override public boolean isCloudEnabled(UUID userId) { return cloud; }
        @Override public void setCloudEnabled(UUID userId, boolean enabled) { calls.add("cloud:" + userId + ":" + enabled); cloud = enabled; }
        @Override public List<RoutingResponse> listPins(UUID userId) { calls.add("pins:" + userId); return List.of(); }
        @Override public RoutingResponse setPin(UUID userId, AiTaskType task, UUID providerId, String modelId) { calls.add("pin:" + userId + ":" + task); return new RoutingResponse(task, providerId, ProviderType.OPENAI, modelId); }
    }

    static class RecordingTester extends ProviderConnectionTester {
        final List<String> calls = new ArrayList<>();

        RecordingTester() {
            super(null, null, null, null);
        }

        @Override
        public TestResultResponse test(UUID userId, UUID providerId) {
            calls.add("test:" + userId);
            return new TestResultResponse(TestStatus.OK, "Connected", "m", Instant.now());
        }
    }

    private final RecordingService service = new RecordingService();
    private final RecordingTester tester = new RecordingTester();
    private final AiProviderController controller = new AiProviderController(service, tester, new com.jobos.aiprovider.catalog.ModelCatalog(new com.jobos.aiprovider.config.AiCatalogProperties()));

    @Test
    void everyEndpointActsOnTheAuthenticatedUserAndNeverOnAnyoneElse() {
        controller.list(authentication);
        controller.create(authentication, new CreateProviderRequest(ProviderType.OPENAI, "sk-live-abcdef1234567890", null, true));
        controller.update(authentication, someoneElse, new UpdateProviderRequest(null, null, false));
        controller.delete(authentication, someoneElse);
        controller.test(authentication, someoneElse);
        controller.settings(authentication);
        controller.setCloudEnabled(authentication, new UpdateCloudSettingsRequest(true));
        controller.routing(authentication);
        controller.setPin(authentication, new SetPinRequest(AiTaskType.COVER_LETTER, someoneElse));

        List<String> all = new ArrayList<>(service.calls);
        all.addAll(tester.calls);
        assertEquals(8, all.size());   // settings() only reads, so it records no call
        // Every recorded call is "operation:<acting user>:..." and the acting user is always me. The id
        // in the path or body (someoneElse) is only ever the thing being acted on, never who is acting.
        for (String call : all) {
            assertEquals(me.toString(), call.split(":")[1]);
        }
    }

    @Test
    void createRespondsCreatedDeleteRespondsNoContentAndTheRestRespondOk() {
        CreateProviderRequest request = new CreateProviderRequest(ProviderType.GEMINI, "sk-live-abcdef1234567890", null, true);

        assertEquals(201, controller.create(authentication, request).getStatusCode().value());
        assertEquals(204, controller.delete(authentication, someoneElse).getStatusCode().value());
        assertEquals(200, controller.list(authentication).getStatusCode().value());
        assertEquals(200, controller.update(authentication, someoneElse, new UpdateProviderRequest(null, null, true)).getStatusCode().value());
        assertEquals(200, controller.test(authentication, someoneElse).getStatusCode().value());
        assertEquals(200, controller.routing(authentication).getStatusCode().value());
    }

    @Test
    void theCloudSwitchEndpointReturnsTheNewState() {
        assertFalse(controller.settings(authentication).getBody().cloudEnabled());

        ResponseEntity<CloudSettingsResponse> on = controller.setCloudEnabled(authentication, new UpdateCloudSettingsRequest(true));
        assertTrue(on.getBody().cloudEnabled());

        ResponseEntity<CloudSettingsResponse> off = controller.setCloudEnabled(authentication, new UpdateCloudSettingsRequest(false));
        assertFalse(off.getBody().cloudEnabled());
    }

    @Test
    void aPinRequestPassesTheTaskAndProviderThrough() {
        UUID provider = UUID.randomUUID();

        RoutingResponse pinned = controller.setPin(authentication, new SetPinRequest(AiTaskType.COVER_LETTER, provider, "gpt-5-mini")).getBody();

        assertEquals(AiTaskType.COVER_LETTER, pinned.task());
        assertEquals(provider, pinned.providerId());
        assertEquals("gpt-5-mini", pinned.modelId());
        assertTrue(controller.models(authentication).getBody().get(ProviderType.OPENAI).contains("gpt-5-mini"));
    }
}
