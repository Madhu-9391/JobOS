package com.jobos.common.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class StructuredExtractionTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test void explicitCompleteJobIsParsedWithoutAnAiCall() {
        var data = StructuredExtraction.structuredJob(mapper, """
                Required skills: Java, Spring Boot, PostgreSQL
                Preferred skills: React.js, Docker
                Years experience: 2
                Education level: bachelors
                Tools: Git
                """).orElseThrow();
        assertTrue(StructuredExtraction.validJob(data));
        assertEquals(List.of("Java", "Spring Boot", "PostgreSQL"),
                mapper.convertValue(data.get("requiredSkills"), List.class));
        assertEquals("React", data.get("preferredSkills").get(0).asText());
        assertEquals(2, data.get("yearsExperience").asInt());
    }

    @Test void ambiguousOrIncompleteJobsAreNotSilentlyReducedToEasyRequirements() {
        String explicit = """
                Required skills: Java
                Preferred skills: none
                Years experience: unknown
                Education level: unknown
                """;
        assertTrue(StructuredExtraction.structuredJob(mapper, explicit).isPresent());
        assertTrue(StructuredExtraction.structuredJob(mapper, explicit + "Must also know Kubernetes and Kafka.").isEmpty());
        assertTrue(StructuredExtraction.structuredJob(mapper, "Required skills: Java\nWe also require 5 years of experience.").isEmpty());
        assertTrue(StructuredExtraction.structuredJob(mapper, explicit + "Required skills: SQL").isEmpty());
    }

    @Test void fallbackResumePreservesOnlyExplicitFactsAndMarksUncertainty() {
        var data = StructuredExtraction.partialResume(mapper, """
                Example Candidate
                Skills: Java, JavaScript, Spring Boot, postgres, Java
                Learning Kubernetes. No professional experience with Docker.
                """).orElseThrow();
        assertTrue(StructuredExtraction.validResume(data));
        assertEquals("RULE_BASED_PARTIAL", data.get("extractionMode").asText());
        assertEquals(List.of("Java", "JavaScript", "Spring Boot", "PostgreSQL"),
                mapper.convertValue(data.get("skills"), List.class));
        assertTrue(data.get("yearsExperience").isNull());
        assertTrue(data.get("educationLevel").isNull());
        assertTrue(data.get("experience").isEmpty());
        assertTrue(data.get("achievements").isEmpty());
        assertTrue(StructuredExtraction.partialResume(mapper, "Skills: No Java experience").isEmpty());
    }

    @Test void malformedProviderOutputIsRejected() throws Exception {
        assertFalse(StructuredExtraction.validJob(mapper.readTree("{\"requiredSkills\":\"Java\"}")));
        assertFalse(StructuredExtraction.validResume(mapper.readTree("{\"skills\":[null]}")));
        assertFalse(StructuredExtraction.validJob(mapper.readTree("""
                {"requiredSkills":["Java"],"preferredSkills":[],"tools":[],"yearsExperience":-5}
                """)));
        assertFalse(StructuredExtraction.validJob(mapper.readTree("""
                {"requiredSkills":[{"skill":"Java"}],"preferredSkills":[],"tools":[]}
                """)));
        assertTrue(StructuredExtraction.validJob(mapper.readTree("""
                {"requiredSkills":["Java"],"preferredSkills":[],"tools":[],"yearsExperience":null,"educationLevel":null}
                """)));
    }

    @Test void prestructuredResumeCanBeUsedWithoutLlm() throws Exception {
        String input = """
                {"skills":["Java"],"keywords":["Java"],"projects":[],"experience":[],"education":[],
                "achievements":[],"yearsExperience":null,"educationLevel":null}
                """;
        assertTrue(StructuredExtraction.structuredResume(mapper, input).isPresent());
        assertTrue(StructuredExtraction.structuredResume(mapper, input + "{}").isEmpty());
    }
}
