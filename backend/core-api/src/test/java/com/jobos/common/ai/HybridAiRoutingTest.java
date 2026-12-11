package com.jobos.common.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.common.metrics.MetricsService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import java.util.Set;
import java.util.ArrayList;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HybridAiRoutingTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final AiCallContext context = AiCallContext.of(AiTaskType.ATS_KEYWORD_EXTRACTION, UUID.randomUUID());
    private AiProvider provider(String name) {
        AiProvider p = mock(AiProvider.class);
        when(p.getName()).thenReturn(name);
        when(p.getCapabilities()).thenReturn(Set.of(AiCapability.JSON_GENERATION, AiCapability.EMBEDDING));
        return p;
    }
    private AiHub hub(AiProvider local, List<AiProvider> cloud) {
        AiHub h = new AiHub(List.of(local), new AiRoutingProperties(), mock(MetricsService.class),
                (ctx, capability) -> cloud);
        ReflectionTestUtils.setField(h, "defaultProviderName", local.getName());
        return h;
    }
    @Test void invalidCloudJsonFallsToNextCloudAndDoesNotCallOllama() throws Exception {
        AiProvider invalid = provider("gemini"), valid = provider("openai"), local = provider("ollama");
        JsonNode good = mapper.readTree("{\"requiredSkills\":[\"Java\"],\"preferredSkills\":[],\"tools\":[]}");
        when(invalid.generateJson(anyString(), anyString())).thenReturn(AiResult.of(mapper.createObjectNode()));
        when(valid.generateJson(anyString(), anyString())).thenReturn(AiResult.of(good));
        AiHub h = hub(local, List.of(invalid, valid));
        assertEquals(good, h.generateJsonValidated(context, "sys", "jd", StructuredExtraction::validJob));
        verify(invalid).generateJson("sys", "jd");
        verify(valid).generateJson("sys", "jd");
        verify(local, never()).generateJson(anyString(), anyString());
    }
    @Test void disablingExtractionFallbackDoesNotCallLocalEvenWhenCloudFails() {
        AiProvider cloud = provider("gemini"), local = provider("ollama");
        when(cloud.generateJson(anyString(), anyString())).thenThrow(new AiProvider.AiProviderException("unavailable"));
        AiHub h = hub(local, List.of(cloud));
        ReflectionTestUtils.setField(h, "extractionLocalFallbackEnabled", false);
        assertThrows(AiProvider.AiProviderException.class,
                () -> h.generateJsonValidated(context, "sys", "jd", StructuredExtraction::validJob));
        verify(local, never()).generateJson(anyString(), anyString());
    }
    @Test void disablingEmbeddingsDoesNotSubstituteIncompatibleCloudVectors() {
        AiProvider cloud = provider("gemini"), local = provider("ollama");
        AiHub h = hub(local, List.of(cloud));
        ReflectionTestUtils.setField(h, "embeddingsEnabled", false);
        assertThrows(AiProvider.AiProviderException.class,
                () -> h.embed(AiCallContext.of(AiTaskType.EMBEDDING, context.userId()), "text"));
        verify(local, never()).embed(anyString());
        verify(cloud, never()).embed(anyString());
    }

    @Test void reportsWhenProviderChainMovesFromCloudToLocalFallback() throws Exception {
        AiProvider cloud = provider("gemini"), local = provider("ollama");
        JsonNode good = mapper.readTree("{\"requiredSkills\":[\"Java\"],\"preferredSkills\":[],\"tools\":[],\"yearsExperience\":null,\"educationLevel\":null}");
        when(cloud.generateJson(anyString(), anyString())).thenThrow(new AiProvider.AiProviderException("unavailable"));
        when(local.generateJson(anyString(), anyString())).thenReturn(com.jobos.common.ai.AiResult.of(good));
        List<String> attempts = new ArrayList<>();

        JsonNode result = hub(local, List.of(cloud)).generateJsonValidated(context, "sys", "jd",
                StructuredExtraction::validJob,
                (provider, fallback) -> attempts.add(provider + ":" + fallback));

        assertEquals(good, result);
        assertEquals(List.of("gemini:false", "ollama:true"), attempts);
    }
}
