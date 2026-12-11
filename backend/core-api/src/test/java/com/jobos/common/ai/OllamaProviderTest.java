package com.jobos.common.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.common.ai.AiProvider.AiProviderException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import org.springframework.http.HttpStatus;

class OllamaProviderTest {

    private MockRestServiceServer server;
    private OllamaProvider provider;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://ollama");
        server = MockRestServiceServer.bindTo(builder).build();
        provider = new OllamaProvider(builder.build(), new ObjectMapper());
        ReflectionTestUtils.setField(provider, "chatModel", "llama3.1:8b");
        ReflectionTestUtils.setField(provider, "embedModel", "nomic-embed-text");
    }

    @Test
    void parsesJsonChatResponseWithOctetStreamContentType() {
        server.expect(requestTo("http://ollama/api/chat"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"message\":{\"content\":\"{\\\"skills\\\":[\\\"Java\\\"]}\"},"
                                + "\"prompt_eval_count\":12,\"eval_count\":3}",
                        MediaType.APPLICATION_OCTET_STREAM));

        var result = provider.generateJson("extract", "resume");

        assertEquals("Java", result.value().get("skills").get(0).asText());
        assertEquals(15, result.usage().totalTokens());
        server.verify();
    }

    @Test
    void translatesNonSuccessHttpResponsesToProviderErrors() {
        server.expect(requestTo("http://ollama/api/chat"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .body("model request timed out"));

        assertThrows(AiProviderException.class, () -> provider.generateJson("extract", "resume"));
        server.verify();
    }
}
