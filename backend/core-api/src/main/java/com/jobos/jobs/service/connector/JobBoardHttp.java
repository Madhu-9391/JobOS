package com.jobos.jobs.service.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Component
public class JobBoardHttp {
    private static final int MAX_BYTES = 12 * 1024 * 1024;
    private final RestClient client;
    private final ObjectMapper mapper;

    public JobBoardHttp(RestClient.Builder builder, ObjectMapper mapper) {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(12));
        this.client = builder.clone().requestFactory(factory).build();
        this.mapper = mapper;
    }

    JsonNode get(String uriTemplate, Object... parameters) {
        return client.get().uri(uriTemplate, parameters).exchange((request, response) -> {
            if (response.getStatusCode().value() != 200) {
                throw new IllegalStateException("Job board returned HTTP " + response.getStatusCode().value());
            }
            byte[] body = response.getBody().readNBytes(MAX_BYTES + 1);
            if (body.length > MAX_BYTES) throw new IllegalStateException("Job board response exceeded the size limit");
            return mapper.readTree(body);
        });
    }

    static JsonNode completeList(JsonNode rows) {
        if (rows == null || !rows.isArray()) throw new IllegalStateException("Job board returned an invalid job list");
        return rows;
    }
}
