package com.jobos.application.service;

import com.jobos.application.entity.Application;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.application.repository.ApplicationEventRepository;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.automationprefs.service.AutomationPreferencesService;
import com.jobos.notification.service.NotificationService;
import com.jobos.referral.entity.Contact;
import com.jobos.referral.entity.ReferralEmail;
import com.jobos.referral.repository.ContactRepository;
import com.jobos.referral.repository.ReferralEmailRepository;
import com.jobos.referral.service.EmployeeEmailDiscoveryService;
import com.jobos.referral.service.ReferralEmailService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import java.util.*;

/** Durable normal/reconciled application work; no external calls in the receipt transaction. */
@Service @RequiredArgsConstructor @Slf4j
public class PostApplicationWorkflow {
    private final JdbcTemplate jdbc;
    private final ApplicationRepository applications;
    private final ApplicationEventRepository events;
    private final ApplicationService applicationService;
    private final JobRepository jobs;
    private final AutomationPreferencesService preferences;
    private final ContactRepository contacts;
    private final ReferralEmailRepository referrals;
    private final EmployeeEmailDiscoveryService discovery;
    private final ReferralEmailService referralService;
    private final NotificationService notifications;

    public record WorkflowStatus(String state,String outcome,java.time.Instant updatedAt){}
    public Optional<WorkflowStatus> status(UUID user,UUID applicationId){
        applications.findByIdAndUserId(applicationId,user).orElseThrow(()->new com.jobos.common.exception.AuthException("APPLICATION_NOT_FOUND","Application not found"));
        return jdbc.query("SELECT state,outcome,updated_at FROM post_application_tasks WHERE application_id=?",
            (rs,n)->new WorkflowStatus(rs.getString(1),rs.getString(2),rs.getTimestamp(3).toInstant()),applicationId).stream().findFirst();
    }

    public void enqueue(UUID applicationId) {
        jdbc.update("INSERT INTO post_application_tasks(application_id) VALUES (?) ON CONFLICT DO NOTHING",applicationId);
    }

    @Scheduled(fixedDelay=30000,initialDelay=20000)
    public void processQueued() {
        // A crashed worker cannot safely replay an external send.
        jdbc.update("UPDATE post_application_tasks SET state='REVIEW',outcome='WORKER_INTERRUPTED',updated_at=now() WHERE state='RUNNING' AND updated_at<now()-interval '30 minutes'");
        List<UUID> ids=jdbc.query("""
            UPDATE post_application_tasks SET state='RUNNING',updated_at=now()
             WHERE application_id IN (SELECT application_id FROM post_application_tasks WHERE state='QUEUED'
                 ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED)
             RETURNING application_id
            """,(rs,n)->rs.getObject(1,UUID.class));
        for(UUID id:ids) {
            try { process(id); }
            catch(RuntimeException failure) {
                log.warn("Post-application workflow needs review for {} ({})",id,failure.getClass().getSimpleName());
                finish(id,"REVIEW","OUTREACH_NEEDS_REVIEW");
                applications.findById(id).ifPresent(a->{
                    applicationService.logEvent(id,"POST_APPLICATION_REVIEW","AGENT:post-application",Map.of("reason","OUTREACH_NEEDS_REVIEW"));
                    notifications.create(a.getUserId(),"POST_APPLICATION_REVIEW","Application saved; outreach needs review",
                        "Your application is recorded. Review contact provider, AI and email settings before retrying outreach.","/applications");
                });
            }
        }
    }

    private boolean replied(UUID id) {return events.existsByApplicationIdAndEventType(id,"RECRUITER_REPLY_RECEIVED");}
    void process(UUID id) {
        var app=applications.findById(id).orElse(null);
        if(app==null)return;
        UUID user=app.getUserId();
        var job=jobs.findVisibleById(app.getJobId(),user).orElse(null);
        if(job==null){finish(id,"REVIEW","JOB_NOT_AVAILABLE");return;}
        notifications.create(user,"APPLICATION_CONFIRMED","Application recorded",
                job.getTitle()+" at "+job.getCompany()+" is saved in your tracker.","/applications");
        applicationService.logEvent(id,"POST_APPLICATION_STARTED","AGENT:post-application",Map.of("jobId",app.getJobId().toString()));
        if(app.getStage()!=Application.Stage.APPLIED || replied(id)){complete(id,"NO_LONGER_AWAITING_REPLY");return;}
        var prefs=preferences.getEntity(user);
        if(!prefs.isAutoDiscoverContacts()&&!prefs.isAutoSendReferrals()){complete(id,"OUTREACH_DISABLED");return;}
        // Never automatically contact a second person if outreach already exists.
        var existing=referrals.findByApplicationIdAndContact_UserIdOrderByCreatedAtDesc(id,user);
        if(!existing.isEmpty()){complete(id,"EXISTING_OUTREACH");return;}
        String domain=preferences.resolveCompanyDomain(user,job.getCompany(),job.getApplyUrl());
        var candidates=contacts.findByUserIdAndCompanyFuzzy(user,job.getCompany());
        var eligible=select(candidates,job.getCompany(),domain,prefs.isAutoSendReferrals());
        if(eligible.isEmpty() && prefs.isAutoDiscoverContacts() && domain!=null) {
            discovery.discover(user,job.getCompany(),domain);
            eligible=select(contacts.findByUserIdAndCompanyFuzzy(user,job.getCompany()),job.getCompany(),domain,prefs.isAutoSendReferrals());
        }
        if(eligible.isEmpty()) {
            finish(id,"REVIEW","NO_ELIGIBLE_CONTACT");
            notifications.create(user,"POST_APPLICATION_REVIEW","Application saved; contact needed",
                "No eligible employee contact was found. Add a contact or configure discovery.","/contacts");
            applicationService.logEvent(id,"POST_APPLICATION_REVIEW","AGENT:post-application",Map.of("reason","NO_ELIGIBLE_CONTACT"));
            return;
        }
        if(replied(id)){complete(id,"REPLY_RECEIVED");return;}
        var contact=eligible.get();
        var draft=referralService.generateDraft(user,contact.getId(),app.getJobId(),id);
        applicationService.logEvent(id,"POST_APPLICATION_REFERRAL_READY","AGENT:post-application",Map.of("referralId",draft.getId().toString()));
        var current=applications.findByIdAndUserId(id,user).orElse(null);
        var refreshed=contacts.findByIdAndUserIdAndActiveTrue(contact.getId(),user).orElse(null);
        if(current!=null&&current.getStage()==Application.Stage.APPLIED&&!replied(id)&&
           preferences.getEntity(user).isAutoSendReferrals()&&draft.getStatus()==ReferralEmail.Status.DRAFT&&refreshed!=null&&verified(refreshed,domain)){
            var sent=referralService.send(user,draft.getId(),draft.getSubject(),draft.getBody());
            if(!EnumSet.of(ReferralEmail.Status.SENT,ReferralEmail.Status.DELIVERED,ReferralEmail.Status.OPENED,ReferralEmail.Status.REPLIED).contains(sent.getStatus())){
                finish(id,"REVIEW","DELIVERY_UNCONFIRMED");
                applicationService.logEvent(id,"POST_APPLICATION_REVIEW","AGENT:post-application",Map.of("reason","DELIVERY_UNCONFIRMED"));
                notifications.create(user,"POST_APPLICATION_REVIEW","Application saved; referral delivery uncertain","Check delivery before sending again.","/contacts");
                return;
            }
            complete(id,"REFERRAL_SENT");return;
        }
        notifications.create(user,"POST_APPLICATION_REFERRAL_READY","Referral draft ready","Review the draft before sending.","/contacts");
        complete(id,"REFERRAL_DRAFT_READY");
    }
    private static Optional<Contact> select(List<Contact> candidates,String company,String domain,boolean autoSend){
        return candidates.stream().filter(Contact::isActive)
            .filter(c->c.getEmail()!=null&&!c.getEmail().isBlank())
            .filter(c->c.getCompany()!=null&&c.getCompany().strip().equalsIgnoreCase(company.strip()))
            .filter(c->!autoSend||verified(c,domain))
            .sorted(Comparator.comparingInt((Contact c)-> recruiter(c)?1:0).reversed()
                .thenComparing(Contact::getConfidenceScore,Comparator.nullsLast(Comparator.reverseOrder())))
            .findFirst();
    }
    private static boolean recruiter(Contact c){return Objects.toString(c.getRole(),"").toLowerCase(Locale.ROOT).matches(".*(recruit|talent acquisition|hiring manager|human resources).*");}
    private static boolean verified(Contact c,String domain){
        if(domain==null||c.getEmail()==null||!c.isEmailVerified()||c.getConfidenceScore()==null||c.getConfidenceScore().doubleValue()<0.90)return false;
        return c.getEmail().toLowerCase(Locale.ROOT).endsWith("@"+domain.toLowerCase(Locale.ROOT));
    }
    private void complete(UUID id,String outcome){
        applicationService.logEvent(id,"POST_APPLICATION_COMPLETED","AGENT:post-application",Map.of("outcome",outcome));
        finish(id,"DONE",outcome);
    }
    private void finish(UUID id,String state,String outcome){
        jdbc.update("UPDATE post_application_tasks SET state=?,outcome=?,updated_at=now() WHERE application_id=? AND state='RUNNING'",state,outcome,id);
    }
}
