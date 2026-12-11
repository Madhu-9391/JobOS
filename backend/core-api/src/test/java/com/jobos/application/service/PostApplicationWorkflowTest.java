package com.jobos.application.service;
import com.jobos.application.entity.Application;
import com.jobos.application.repository.*;
import com.jobos.automationprefs.entity.UserAutomationPreferences;
import com.jobos.automationprefs.service.AutomationPreferencesService;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.notification.service.NotificationService;
import com.jobos.referral.entity.*;
import com.jobos.referral.repository.*;
import com.jobos.referral.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import java.math.BigDecimal;
import static org.mockito.Mockito.*;
class PostApplicationWorkflowTest {
 @Test void verifiedRecruiterOutreachUsesCurrentPermissionAndNeverRepeatsExistingOutreach() {
    var jdbc=mock(JdbcTemplate.class);var apps=mock(ApplicationRepository.class);var events=mock(ApplicationEventRepository.class);
    var service=mock(ApplicationService.class);var jobs=mock(JobRepository.class);var prefs=mock(AutomationPreferencesService.class);
    var contacts=mock(ContactRepository.class);var referrals=mock(ReferralEmailRepository.class);var discovery=mock(EmployeeEmailDiscoveryService.class);
    var referral=mock(ReferralEmailService.class);var notify=mock(NotificationService.class);
    var workflow=new PostApplicationWorkflow(jdbc,apps,events,service,jobs,prefs,contacts,referrals,discovery,referral,notify);
    var id=UUID.randomUUID();var user=UUID.randomUUID();var job=UUID.randomUUID();var contactId=UUID.randomUUID();var draftId=UUID.randomUUID();
    var app=Application.builder().id(id).userId(user).jobId(job).stage(Application.Stage.APPLIED).build();
    var c=Contact.builder().id(contactId).userId(user).company("Acme").name("Fixture").role("Recruiter").email("fixture@acme.com").emailVerified(true).confidenceScore(BigDecimal.valueOf(.95)).build();
    var draft=ReferralEmail.builder().id(draftId).contactId(contactId).applicationId(id).status(ReferralEmail.Status.DRAFT).subject("Fixture").body("Test").build();
    when(apps.findById(id)).thenReturn(Optional.of(app));when(apps.findByIdAndUserId(id,user)).thenReturn(Optional.of(app));
    when(jobs.findVisibleById(job,user)).thenReturn(Optional.of(Job.builder().id(job).title("Engineer").company("Acme").applyUrl("https://acme.com/job").build()));
    when(prefs.getEntity(user)).thenReturn(UserAutomationPreferences.builder().userId(user).autoSendReferrals(true).build());
    when(prefs.resolveCompanyDomain(user,"Acme","https://acme.com/job")).thenReturn("acme.com");
    when(contacts.findByUserIdAndCompanyFuzzy(user,"Acme")).thenReturn(List.of(c));
    when(contacts.findByIdAndUserIdAndActiveTrue(contactId,user)).thenReturn(Optional.of(c));
    when(referral.generateDraft(user,contactId,job,id)).thenReturn(draft);
    when(referral.send(user,draftId,"Fixture","Test")).thenReturn(ReferralEmail.builder().status(ReferralEmail.Status.SENT).build());
    workflow.process(id);verify(referral).send(user,draftId,"Fixture","Test");
    when(referrals.findByApplicationIdAndContact_UserIdOrderByCreatedAtDesc(id,user)).thenReturn(List.of(draft));
    workflow.process(id);verify(referral,times(1)).send(user,draftId,"Fixture","Test");
    when(events.existsByApplicationIdAndEventType(id,"RECRUITER_REPLY_RECEIVED")).thenReturn(true);
    workflow.process(id);verify(referral,times(1)).generateDraft(user,contactId,job,id);
 }
}
