package com.jobos.copilot.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.browseragent.service.AgentProtocol;
import com.jobos.browseragent.service.BrowserAgentService;
import com.jobos.common.exception.AuthException;
import com.jobos.copilot.dto.AutomationSessionResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

/** Routes the existing Copilot contract to the isolated cloud worker or the account's explicitly
 * paired local browser. The persisted session route, never device availability, chooses follow-up
 * actions. This prevents mixing sessions or accidentally falling back after uncertain submissions. */
@Service
public class AutomationTransport {
    private static final Set<String> STATUSES=Set.of("AWAITING_REVIEW","BLOCKED_CAPTCHA","BLOCKED_MFA",
            "BLOCKED_USER_INPUT","BLOCKED_REQUIRED_FIELDS","SUBMITTED","SUBMISSION_UNVERIFIED","FAILED","EXPIRED");
    private final RestClient cloud;
    private final BrowserAgentService desktop;
    private final ObjectMapper mapper;

    public AutomationTransport(@org.springframework.beans.factory.annotation.Qualifier("automationRestClient") RestClient automationRestClient, BrowserAgentService desktop,ObjectMapper mapper) {
        this.cloud=automationRestClient; this.desktop=desktop; this.mapper=mapper;
    }
    public UUID prepareStart(UUID userId) { return prepareStart(userId, true); }
    public UUID prepareStart(UUID userId, boolean requireLocalBrowser) {
        UUID device=desktop.prepareStart(userId);
        if (device==null) throw new AuthException("LOCAL_BROWSER_REQUIRED",
                "Pair and connect your desktop in Settings, then authorize the current Chrome or Edge browser. Both normal and automatic applications require a local browser.");
        return device;
    }

    public AutomationSessionResponse create(UUID userId, UUID deviceId,String path,Object body) {
        if (deviceId==null) throw new AuthException("LOCAL_BROWSER_REQUIRED", "Connect your local browser before starting an application.");
        if (!AgentProtocol.isCreate("POST",path)) throw new IllegalArgumentException("Unsupported create path");
        var response=decode(desktop.invoke(userId,deviceId,"POST",path,body),null);
        if ("/automate/profile-sync/session".equals(path) && "SUBMITTED".equals(response.status())) throw invalidResult();
        desktop.bindSession(userId,deviceId,response.id());
        return response;
    }
    public AutomationSessionResponse session(UUID userId,String sessionId,String method,String suffix,Object body) {
        UUID device=desktop.sessionDevice(userId,sessionId);
        if (device==null) {
            RestClient.RequestBodySpec request=cloud.method(HttpMethod.valueOf(method)).uri("/automate/session/{id}"+suffix,sessionId);
            if (body!=null) request.body(body);
            return request.retrieve().body(AutomationSessionResponse.class);
        }
        if ("/interaction".equals(suffix)) throw new AuthException("LOCAL_BROWSER_INTERACTION_REQUIRED",
                "Use your visible local Chrome or Edge window for this interaction, then click Continue in JobOS.");
        return decode(desktop.invoke(userId,device,method,"/automate/session/"+sessionId+suffix,body),sessionId);
    }
    public void discard(UUID userId,String sessionId) {
        UUID device=desktop.sessionDevice(userId,sessionId);
        if (device==null) {
            cloud.post().uri("/automate/session/{id}/discard",sessionId).retrieve().toBodilessEntity();
            return;
        }
        var result=desktop.invoke(userId,device,"POST","/automate/session/"+sessionId+"/discard",null);
        requireSuccess(result);
        if (result.httpStatus()!=204) throw invalidResult();
    }
    private AutomationSessionResponse decode(BrowserAgentService.AgentResult result,String expectedId) {
        requireSuccess(result);
        if (result.httpStatus()!=200 || result.body()==null || !result.body().isObject()) throw invalidResult();
        try {
            AutomationSessionResponse response=mapper.treeToValue(result.body(),AutomationSessionResponse.class);
            if (response==null || !AgentProtocol.isSessionId(response.id())
                    || (expectedId!=null && !expectedId.equals(response.id()))
                    || response.status()==null || !STATUSES.contains(response.status())
                    || response.platform()==null || response.applicationUrl()==null
                    || response.applicationUrl().length()>2048
                    || (response.message()!=null && response.message().length()>1000)
                    || response.detectedFields()==null || response.detectedFields().size()>500
                    || (response.unresolvedRequiredFields()!=null && response.unresolvedRequiredFields().size()>500)
                    || response.createdAt()<=0 || response.createdAt()>System.currentTimeMillis()+120_000) throw invalidResult();
            if ("SUBMITTED".equals(response.status()) && (response.screenshotBase64()==null || response.screenshotBase64().isBlank())) throw invalidResult();
            return response;
        } catch (JsonProcessingException | IllegalArgumentException error) { throw invalidResult(); }
    }
    private static AuthException invalidResult() { return new AuthException("INVALID_AGENT_RESULT","Desktop browser returned an invalid result. Verify the employer page before retrying."); }
    private static void requireSuccess(BrowserAgentService.AgentResult result) {
        int status=result.httpStatus();
        if (status<200 || status>=300) {
            String code=result.body()==null?"":result.body().path("code").asText("");
            if ("CURRENT_BROWSER_REQUIRED".equals(code) || status==428) throw new AuthException("CURRENT_BROWSER_REQUIRED",
                    "Authorize a local Chrome or Edge debugging connection and restart the desktop agent. No isolated browser was opened.");
            if ("BROWSER_CAPACITY".equals(code) || status==503) throw new AuthException("BROWSER_AGENT_BUSY",
                    "The local browser is busy. Finish or close an existing application tab, then retry. No new application was submitted.");
            if (status==404) throw new AuthException("COPILOT_SESSION_EXPIRED", "This browser session is no longer active. Start a new session.");
            if (status==409) throw new AuthException("BROWSER_AGENT_BUSY", "Another action is in progress. Review the browser before retrying.");
            if (status==502 || status==504) throw new AuthException("BROWSER_AGENT_OUTCOME_UNKNOWN", "The browser response was interrupted. Check the employer page before retrying.");
            throw new AuthException("BROWSER_AGENT_REQUEST_FAILED", "The local browser could not complete this action. Check the employer tab and retry only if the action did not complete.");

        }
    }
}
