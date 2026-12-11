package com.jobos.aiprovider.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.aiprovider.adapter.CloudProviderException;
import com.jobos.aiprovider.adapter.ProviderEndpoints;
import com.jobos.aiprovider.catalog.ModelCatalog;
import com.jobos.aiprovider.config.AiCatalogProperties;
import com.jobos.aiprovider.config.AiCloudProperties;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.aiprovider.entity.UserAiProvider;
import com.jobos.common.ai.AiTaskType;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class LiveModelInventoryTest {
    @Test void geminiPaginationCacheAndPerCredentialQuarantine() throws Exception {
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        AtomicInteger calls=new AtomicInteger();
        server.createContext("/v1beta/models", ex -> {
            calls.incrementAndGet();
            String body=ex.getRequestURI().getQuery().contains("pageToken=")
                    ? """
                      {"models":[{"name":"models/gemini-3.5-flash-lite","supportedGenerationMethods":["generateContent"]},
                      {"name":"models/gemini-3.5-flash-image","supportedGenerationMethods":["generateContent"]}]}
                      """
                    : """
                      {"models":[{"name":"models/gemini-2.5-flash-lite","supportedGenerationMethods":["generateContent"]},
                      {"name":"models/gemini-3.5-flash","supportedGenerationMethods":["generateContent"]},
                      {"name":"models/gemini-embedding-001","supportedGenerationMethods":["embedContent"]}],"nextPageToken":"next"}
                      """;
            byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200,bytes.length); try(var out=ex.getResponseBody()){out.write(bytes);}
        });
        server.start();
        try {
            var config=new AiCloudProperties();
            config.getEndpoints().put("gemini","http://127.0.0.1:"+server.getAddress().getPort());
            var inventory=new LiveModelInventory(new ProviderEndpoints(config),new ObjectMapper());
            var provider=UserAiProvider.builder().id(UUID.randomUUID()).providerType(ProviderType.GEMINI).build();
            var found=inventory.get(provider,"test-key-one");
            assertEquals(LiveModelInventory.Status.LIVE,found.status());
            assertEquals(3,found.models().size());
            assertEquals(2,calls.get());
            var ranking=new ModelCatalog(new AiCatalogProperties()).rankLive(AiTaskType.ATS_KEYWORD_EXTRACTION,Map.of(ProviderType.GEMINI,found.models()));
            assertEquals("gemini-3.5-flash-lite",ranking.getFirst().model());
            inventory.failureHandler(provider,"test-key-one","gemini-2.5-flash-lite")
                    .accept(new CloudProviderException(CloudProviderException.Kind.MODEL_UNAVAILABLE,"retired"));
            assertFalse(inventory.allowed(provider,"test-key-one","gemini-2.5-flash-lite"));
            assertFalse(inventory.get(provider,"test-key-one").models().contains("gemini-2.5-flash-lite"));
            assertEquals(2,calls.get());
            assertTrue(inventory.get(provider,"test-key-two").models().contains("gemini-2.5-flash-lite"));
            assertEquals(4,calls.get());
        } finally { server.stop(0); }
    }

    @Test void stableTaskAppropriateModelsRankAheadOfPreviewAndProvidersAreInterleaved() {
        var catalog=new ModelCatalog(new AiCatalogProperties());
        var ranked=catalog.rankLive(AiTaskType.RESUME_EXTRACTION,Map.of(
            ProviderType.GEMINI,List.of("gemini-3.5-flash","gemini-2.5-flash","gemini-4-flash-preview"),
            ProviderType.OPENAI,List.of("gpt-5-mini","gpt-5.2-mini")));
        assertEquals("gpt-5.2-mini",ranked.getFirst().model());
        assertEquals("gemini-3.5-flash",ranked.get(1).model());
        assertEquals("gemini-4-flash-preview",ranked.getLast().model());
    }

    @Test void rejectedInventoryAuthenticationDoesNotExposeCredentials() throws Exception {
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/models", ex -> {ex.sendResponseHeaders(403,-1);ex.close();});
        server.start();
        try {
            var config=new AiCloudProperties();
            config.getEndpoints().put("deepseek","http://127.0.0.1:"+server.getAddress().getPort());
            var inventory=new LiveModelInventory(new ProviderEndpoints(config),new ObjectMapper());
            var provider=UserAiProvider.builder().id(UUID.randomUUID()).providerType(ProviderType.DEEPSEEK).build();
            var found=inventory.get(provider,"test-secret");
            assertEquals(LiveModelInventory.Status.UNAVAILABLE,found.status());
            assertEquals("AUTH",found.reason());
            assertTrue(found.models().isEmpty());
            assertFalse(found.toString().contains("test-secret"));
        } finally { server.stop(0); }
    }
}
