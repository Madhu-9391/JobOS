package com.jobos.jobs;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.common.ai.AiHub;
import com.jobos.common.ai.AiProvider;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.service.AtsScoringService;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeEmbeddingDao;
import com.jobos.common.metrics.MetricsService;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PreliminaryAtsScoringTest {
 @Test void outageProducesHonestPreliminaryScoreAndDoesNotRepeatProviderCalls() throws Exception {
    var hub=mock(AiHub.class);
    var mapper=new ObjectMapper();
    var service=new AtsScoringService(hub,mapper,mock(ResumeEmbeddingDao.class),mock(MetricsService.class));
    var user=UUID.randomUUID();
    var resume=Resume.builder().userId(user).rawText("Technical Skills\nProgramming: Java\nFrameworks: React.js, Spring Security\nProjects\nNo experience with Kafka")
        .extractedJson(mapper.readTree("{\"skills\":[\"Java\"]}")).build();
    var job=Job.builder().title("Engineer").description("JavaScript, React.js, Spring Security, Kafka required.").build();
    when(hub.generateJsonValidated(any(),anyString(),anyString(),any())).thenThrow(new AiProvider.AiProviderException("provider unavailable"));
    var initial=service.preliminary(resume,job);
    assertTrue(initial.contextualRationale().startsWith("PRELIMINARY:"));
    verifyNoInteractions(hub);
    var first=service.score(resume,job);
    assertEquals(initial,first);
    assertTrue(first.contextualRationale().startsWith("PRELIMINARY:"));
    assertTrue(first.matchedSkills().stream().anyMatch(s->s.startsWith("React")));
    assertTrue(first.matchedSkills().contains("Spring Security"));
    assertFalse(first.matchedSkills().contains("Java"));
    assertTrue(first.missingSkills().contains("Kafka"));
    assertTrue(first.missingSkills().contains("JavaScript"));
    assertTrue(first.totalScore()<=60);
    assertEquals(0,first.contextualScore());
    assertEquals(first,service.score(resume,job));
    verify(hub,times(1)).generateJsonValidated(any(),anyString(),anyString(),any());
 }
}
