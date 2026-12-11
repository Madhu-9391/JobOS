package com.jobos.resume;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.common.ai.AiHub;
import com.jobos.common.ai.AiProvider;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeEmbeddingDao;
import com.jobos.resume.repository.ResumeRepository;
import com.jobos.resume.service.ResumeExtractionService;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HybridResumeExtractionTest {
    @Test void localAndCloudOutageStillSavesAnExplicitPartialResume() {
        AiHub hub=mock(AiHub.class);
        ResumeRepository repo=mock(ResumeRepository.class);
        ResumeEmbeddingDao dao=mock(ResumeEmbeddingDao.class);
        UUID user=UUID.randomUUID();
        when(repo.findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(user, Resume.Type.MASTER))
                .thenReturn(Optional.empty());
        when(repo.saveAndFlush(any(Resume.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(hub.generateJsonValidated(any(), anyString(), anyString(), any(), any()))
                .thenThrow(new AiProvider.AiProviderException("no provider"));
        when(hub.embed(any(), anyString())).thenThrow(new AiProvider.AiProviderException("disabled"));
        String text="Example candidate\nSkills: Java, Spring Boot, SQL\nNo experience with Docker.";
        var result=new ResumeExtractionService(hub,repo,dao,new ObjectMapper(),new com.jobos.resume.service.ResumeUploadProgressService()).uploadMasterResume(user,text);
        assertEquals(text,result.getRawText());
        assertEquals(user,result.getUserId());
        assertEquals("RULE_BASED_PARTIAL",result.getExtractedJson().get("extractionMode").asText());
        assertEquals(3,result.getExtractedJson().get("skills").size());
        verify(repo).saveAndFlush(any(Resume.class));
        verify(dao,never()).updateEmbedding(any(),any());
    }
    @Test void unstructuredInputWithoutProvidersFailsInsteadOfInventingFacts() {
        AiHub hub=mock(AiHub.class);
        ResumeRepository repo=mock(ResumeRepository.class);
        ResumeEmbeddingDao dao=mock(ResumeEmbeddingDao.class);
        when(hub.generateJsonValidated(any(),anyString(),anyString(),any(),any()))
                .thenThrow(new AiProvider.AiProviderException("no provider"));
        assertThrows(AiProvider.AiProviderException.class, () ->
                new ResumeExtractionService(hub,repo,dao,new ObjectMapper(),new com.jobos.resume.service.ResumeUploadProgressService())
                        .uploadMasterResume(UUID.randomUUID(),"An unstructured profile without any explicit skills."));
        verify(repo,never()).saveAndFlush(any(Resume.class));
    }

    @Test void commonBulletedSkillSectionStillSavesWhenAiProviderIsUnavailable() {
        AiHub hub=mock(AiHub.class);
        ResumeRepository repo=mock(ResumeRepository.class);
        ResumeEmbeddingDao dao=mock(ResumeEmbeddingDao.class);
        UUID user=UUID.randomUUID();
        when(repo.findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(user, Resume.Type.MASTER))
                .thenReturn(Optional.empty());
        when(repo.saveAndFlush(any(Resume.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(hub.generateJsonValidated(any(), anyString(), anyString(), any(), any()))
                .thenThrow(new AiProvider.AiProviderException("provider unavailable"));
        when(hub.embed(any(), anyString())).thenThrow(new AiProvider.AiProviderException("disabled"));
        String text="Example candidate\nCore Skills\n- Java\n• Python\n▪ PostgreSQL\nProfessional Experience";

        var result=new ResumeExtractionService(hub,repo,dao,new ObjectMapper(),new com.jobos.resume.service.ResumeUploadProgressService()).uploadMasterResume(user,text);

        assertEquals("RULE_BASED_PARTIAL",result.getExtractedJson().get("extractionMode").asText());
        assertEquals(java.util.List.of("Java", "Python", "PostgreSQL"),
                new ObjectMapper().convertValue(result.getExtractedJson().get("skills"), java.util.List.class));
        verify(repo).saveAndFlush(any(Resume.class));
    }
}
