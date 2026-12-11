package com.jobos.discovery;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.discovery.controller.DiscoveryController;
import com.jobos.discovery.dto.ApifyStatusResponse;
import com.jobos.discovery.dto.ConnectApifyRequest;
import com.jobos.discovery.dto.CreateSourceRequest;
import com.jobos.discovery.dto.SourceResponse;
import com.jobos.discovery.dto.UpdateSourceRequest;
import com.jobos.discovery.entity.DiscoverySource.Portal;
import com.jobos.discovery.service.ApifyCredentialService;
import com.jobos.discovery.service.DiscoveryExecutionService;
import com.jobos.discovery.service.DiscoverySourceService;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The controller is thin; what matters is that the acting user comes only from the principal, and the statuses are right. */
class DiscoveryControllerTest {

    private final UUID me = UUID.randomUUID();
    private final UUID someoneElse = UUID.randomUUID();
    private final Authentication authentication = new UsernamePasswordAuthenticationToken(me, null);
    private final List<String> calls = new ArrayList<>();

    private SourceResponse response() {
        return new SourceResponse(UUID.randomUUID(), "s", Portal.OTHER, "a~b", null, null, 50, 1440, false, null, null, null, null, Instant.now());
    }

    private final ApifyCredentialService credentials = new ApifyCredentialService(null, null, null, null, null, null) {
        @Override public ApifyStatusResponse status(UUID userId) { calls.add("status:" + userId); return new ApifyStatusResponse(true, "abcd", "me"); }
        @Override public ApifyStatusResponse connect(UUID userId, String token) { calls.add("connect:" + userId); return new ApifyStatusResponse(true, "abcd", "me"); }
        @Override public void disconnect(UUID userId) { calls.add("disconnect:" + userId); }
    };

    private final DiscoverySourceService sources = new DiscoverySourceService(null, null, null) {
        @Override public List<SourceResponse> list(UUID userId) { calls.add("list:" + userId); return List.of(); }
        @Override public SourceResponse create(UUID userId, CreateSourceRequest r) { calls.add("create:" + userId); return response(); }
        @Override public SourceResponse update(UUID userId, UUID id, UpdateSourceRequest r) { calls.add("update:" + userId); return response(); }
        @Override public void delete(UUID userId, UUID id) { calls.add("delete:" + userId); }
    };

    private final DiscoveryController controller =
            new DiscoveryController(credentials, sources, org.mockito.Mockito.mock(DiscoveryExecutionService.class));

    @Test
    void everyEndpointActsOnTheAuthenticatedUserNeverOnAnyoneElse() throws Exception {
        JsonNode input = new ObjectMapper().readTree("{}");
        controller.apifyStatus(authentication);
        controller.connectApify(authentication, new ConnectApifyRequest("apify_api_SomeToken123456"));
        controller.disconnectApify(authentication);
        controller.sources(authentication);
        controller.createSource(authentication, new CreateSourceRequest("s", Portal.OTHER, "a/b", input, null, null, null, false));
        controller.updateSource(authentication, someoneElse, new UpdateSourceRequest(null, null, null, null, null, null, true, null));
        controller.deleteSource(authentication, someoneElse);

        assertEquals(7, calls.size());
        for (String call : calls) {
            assertEquals(me.toString(), call.split(":")[1]);   // the id in the path is only ever the thing acted on, never who is acting
        }
    }

    @Test
    void createRespondsCreatedDeleteRespondsNoContentTheRestOk() throws Exception {
        JsonNode input = new ObjectMapper().readTree("{}");

        assertEquals(201, controller.createSource(authentication, new CreateSourceRequest("s", Portal.OTHER, "a/b", input, null, null, null, false)).getStatusCode().value());
        assertEquals(204, controller.deleteSource(authentication, someoneElse).getStatusCode().value());
        assertEquals(204, controller.disconnectApify(authentication).getStatusCode().value());
        assertEquals(200, controller.sources(authentication).getStatusCode().value());
        assertEquals(200, controller.apifyStatus(authentication).getStatusCode().value());
        assertEquals(200, controller.connectApify(authentication, new ConnectApifyRequest("apify_api_SomeToken123456")).getStatusCode().value());
    }
}
