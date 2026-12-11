package com.jobos.browseragent.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.auth.repository.UserRepository;
import com.jobos.browseragent.dto.BrowserAgentPairing;
import com.jobos.browseragent.dto.BrowserAgentStatus;
import com.jobos.common.crypto.SecretCipher;
import com.jobos.common.exception.AuthException;
import com.jobos.common.ratelimit.RateLimiter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Outbound desktop polling with durable ownership and single-delivery commands.
 * Browser mutations are never redelivered: a lost result is an uncertain outcome, not permission
 * to submit again. Sensitive transient data is encrypted at rest and purged after use/expiry.
 */
@Service
public class BrowserAgentService {
    private static final Duration ONLINE_WINDOW = Duration.ofSeconds(20);
    private static final Duration COMMAND_TTL = Duration.ofSeconds(150);
    private static final int MAX_JSON_CHARS = 14_000_000;
    private static final int MAX_JSON_BYTES = 16 * 1024 * 1024;
    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final SecretCipher cipher;
    private final ObjectMapper mapper;
    private final RateLimiter limiter;
    private final boolean enabled;
    private final Instant unverifiedTestUntil;

    // Test-only exception: off by default, ignored in production, and automatically expires.
    private boolean allowUnverifiedTest() {
        return unverifiedTestUntil != null && Instant.now().isBefore(unverifiedTestUntil);
    }

    public BrowserAgentService(JdbcTemplate jdbc, UserRepository users, SecretCipher cipher,
            ObjectMapper mapper, RateLimiter limiter, boolean enabled) {
        this(jdbc, users, cipher, mapper, limiter, enabled, false, "");
    }

    @org.springframework.beans.factory.annotation.Autowired
    public BrowserAgentService(JdbcTemplate jdbc, UserRepository users, SecretCipher cipher,
            ObjectMapper mapper, RateLimiter limiter, @Value("${JOBOS_LOCAL_AGENT_ENABLED:false}") boolean enabled,
            @Value("${jobos.production-mode:false}") boolean production,
            @Value("${JOBOS_LOCAL_AGENT_UNVERIFIED_TEST_UNTIL:}") String testUntil) {
        this.jdbc = jdbc; this.users = users; this.cipher = cipher; this.mapper = mapper;
        this.limiter = limiter; this.enabled = enabled;
        Instant deadline = null;
        if (!production && testUntil != null && !testUntil.isBlank()) {
            Instant requested = Instant.parse(testUntil);
            Instant now = Instant.now();
            if (requested.isAfter(now) && !requested.isAfter(now.plus(Duration.ofHours(4)))) deadline = requested;
        }
        this.unverifiedTestUntil = deadline;
    }

    private record Device(UUID id, UUID userId, String label, Instant lastSeen) { }
    public record AgentCommand(UUID commandId, String method, String path, JsonNode body, Instant expiresAt) { }
    public record AgentResult(int httpStatus, JsonNode body) { }
    private record StoredCommand(UUID id, String method, String path, byte[] payload, int keyVersion, Instant expiresAt) { }
    private record StoredResult(String state, Integer status, byte[] result, int keyVersion) { }

    private void requireEnabled() {
        if (!enabled) throw new AuthException("BROWSER_AGENT_DISABLED", "Desktop browser execution is disabled on this server.");
    }
    private void rate(String key, int count) {
        if (!limiter.tryAcquire("browser-agent:" + key, count, Duration.ofMinutes(1))) {
            throw new AuthException("TOO_MANY_ATTEMPTS", "Too many browser agent requests. Try again shortly.");
        }
    }
    private static Instant instant(Timestamp timestamp) { return timestamp == null ? null : timestamp.toInstant(); }
    private static boolean online(Device d) {
        return d != null && d.lastSeen() != null && d.lastSeen().isAfter(Instant.now().minus(ONLINE_WINDOW));
    }
    private Device activeDevice(UUID userId) {
        return jdbc.query("""
            SELECT d.id, d.user_id, d.label, d.last_seen_at FROM browser_agent_devices d
            JOIN users u ON u.id=d.user_id WHERE d.user_id=? AND d.revoked_at IS NULL AND u.deleted_at IS NULL
            """, (rs,n) -> new Device(rs.getObject("id",UUID.class),rs.getObject("user_id",UUID.class),
                rs.getString("label"),instant(rs.getTimestamp("last_seen_at"))), userId).stream().findFirst().orElse(null);
    }
    public BrowserAgentStatus status(UUID userId) {
        Device d=activeDevice(userId);
        return new BrowserAgentStatus(enabled,d!=null,enabled && online(d),d==null?null:d.id(),d==null?null:d.label(),d==null?null:d.lastSeen());
    }
    @Transactional
    public BrowserAgentPairing pair(UUID userId, String label) {
        requireEnabled(); rate("pair:"+userId, 5);
        var user=users.findActiveByIdForUpdate(userId).orElseThrow(() -> new AuthException("USER_NOT_FOUND","Account not found"));
        if (!user.isEmailVerified() && !allowUnverifiedTest()) throw new AuthException("BROWSER_AGENT_EMAIL_REQUIRED","Verify your email before pairing a desktop.");
        if (activeDevice(userId)!=null) throw new AuthException("BROWSER_AGENT_ALREADY_PAIRED","Disconnect your existing desktop before pairing another.");
        if (label==null || label.isBlank() || label.length()>80) throw new AuthException("INVALID_DEVICE_LABEL","Enter a device name of up to 80 characters.");
        UUID id=UUID.randomUUID(); String token=AgentProtocol.issueToken();
        jdbc.update("INSERT INTO browser_agent_devices(id,user_id,label,token_digest) VALUES (?,?,?,?)",id,userId,label.strip(),AgentProtocol.digest(token));
        return new BrowserAgentPairing(id,userId,token);
    }
    @Transactional
    public void revoke(UUID userId) {
        // Revocation must remain available even when the feature is globally disabled.
        users.findActiveByIdForUpdate(userId).orElseThrow(() -> new AuthException("USER_NOT_FOUND","Account not found"));
        List<UUID> ids=jdbc.query("UPDATE browser_agent_devices SET revoked_at=now() WHERE user_id=? AND revoked_at IS NULL RETURNING id",
                (rs,n)->rs.getObject(1,UUID.class),userId);
        for (UUID id:ids) jdbc.update("UPDATE browser_agent_commands SET state='EXPIRED', payload=NULL, result=NULL WHERE device_id=? AND state IN ('QUEUED','DELIVERED','COMPLETED')",id);
    }
    private Device authenticate(String token) {
        requireEnabled();
        if (!AgentProtocol.validToken(token)) throw invalidToken();
        Device d=jdbc.query("""
            SELECT d.id,d.user_id,d.label,d.last_seen_at FROM browser_agent_devices d
            JOIN users u ON u.id=d.user_id
            WHERE d.token_digest=? AND d.revoked_at IS NULL AND u.deleted_at IS NULL AND (u.email_verified=true OR ?)
            FOR UPDATE OF d
            """,(rs,n)->new Device(rs.getObject("id",UUID.class),rs.getObject("user_id",UUID.class),
                rs.getString("label"),instant(rs.getTimestamp("last_seen_at"))),AgentProtocol.digest(token),allowUnverifiedTest()).stream().findFirst().orElseThrow(BrowserAgentService::invalidToken);
        rate("worker:"+d.id(),100);
        jdbc.update("UPDATE browser_agent_devices SET last_seen_at=now() WHERE id=?",d.id());
        return d;
    }
    private static AuthException invalidToken() { return new AuthException("INVALID_BROWSER_AGENT_TOKEN","Desktop credential is invalid or revoked."); }

    @Transactional
    public AgentCommand poll(String token) {
        Device d=authenticate(token);
        StoredCommand command=jdbc.query("""
            SELECT id,method,path,payload,key_version,expires_at FROM browser_agent_commands
            WHERE device_id=? AND state='QUEUED' AND expires_at > now()
            ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED
            """,(rs,n)->new StoredCommand(rs.getObject("id",UUID.class),rs.getString("method"),rs.getString("path"),
                rs.getBytes("payload"),rs.getInt("key_version"),rs.getTimestamp("expires_at").toInstant()),d.id()).stream().findFirst().orElse(null);
        if (command==null) return null;
        if (!AgentProtocol.isAllowed(command.method(),command.path())) throw new IllegalStateException("Invalid stored browser command");
        JsonNode body=decode(command.payload(),command.keyVersion(),aad(d.id(),command.id(),"command"));
        jdbc.update("UPDATE browser_agent_commands SET state='DELIVERED',delivered_at=now(),payload=NULL WHERE id=?",command.id());
        return new AgentCommand(command.id(),command.method(),command.path(),body,command.expiresAt());
    }
    @Transactional
    public UUID authorizeFormAnswer(String token,UUID commandId) {
        Device d=authenticate(token);
        var path=jdbc.query("SELECT path FROM browser_agent_commands WHERE id=? AND device_id=? AND state='DELIVERED' AND method='POST' AND expires_at>now()",
            (rs,n)->rs.getString(1),commandId,d.id()).stream().findFirst().orElse("");
        if(!"/automate/session".equals(path) && !(path.endsWith("/continue")&&AgentProtocol.isAllowed("POST",path)))
            throw new AuthException("AGENT_COMMAND_EXPIRED","AI answers require an active application command.");
        if(!limiter.tryAcquire("browser-answer-command:"+commandId,6,Duration.ofMinutes(3)) ||
           !limiter.tryAcquire("browser-answer-user:"+d.userId(),20,Duration.ofMinutes(1)))
            throw new AuthException("TOO_MANY_ATTEMPTS","AI form answer limit reached; review remaining fields manually.");
        return d.userId();
    }
    @Transactional
    public void complete(String token, UUID commandId, int httpStatus, JsonNode body) {
        Device d=authenticate(token);
        if (commandId==null || httpStatus<200 || httpStatus>599) throw new AuthException("INVALID_AGENT_RESULT","Invalid desktop response.");
        // Do not store the raw error body from an external browser process.
        byte[] encrypted=encode(httpStatus>=200 && httpStatus<300 ? body : null,aad(d.id(),commandId,"result"));
        int updated=jdbc.update("""
            UPDATE browser_agent_commands SET state='COMPLETED', result=?, http_status=?, completed_at=now()
            WHERE id=? AND device_id=? AND state='DELIVERED' AND expires_at > now()
            """,encrypted,httpStatus,commandId,d.id());
        if (updated!=1) throw new AuthException("AGENT_COMMAND_EXPIRED","This desktop command is no longer active. Do not repeat an uncertain submission.");
    }

    /** Select the user's explicit desktop route before claiming an external side effect. */
    public UUID prepareStart(UUID userId) {
        Device d=activeDevice(userId);
        if (d==null) return null;
        requireEnabled();
        if (!online(d)) throw new AuthException("BROWSER_AGENT_OFFLINE","Start your paired desktop agent. JobOS will not silently switch to a cloud browser.");
        return d.id();
    }
    public UUID sessionDevice(UUID userId,String sessionId) {
        return jdbc.query("SELECT device_id FROM browser_agent_session_routes WHERE session_id=? AND user_id=?",
            (rs,n)->rs.getObject(1,UUID.class),sessionId,userId).stream().findFirst().orElse(null);
    }
    public void bindSession(UUID userId,UUID deviceId,String sessionId) {
        if (!AgentProtocol.isSessionId(sessionId)) throw new AuthException("INVALID_AGENT_RESULT","Invalid desktop session identifier.");
        int inserted=jdbc.update("""
            INSERT INTO browser_agent_session_routes(session_id,user_id,device_id)
            SELECT ?,?,? WHERE NOT EXISTS(SELECT 1 FROM application_copilot_sessions WHERE session_id=?)
            ON CONFLICT (session_id) DO NOTHING
            """,sessionId,userId,deviceId,sessionId);
        if (inserted!=1) throw new AuthException("INVALID_AGENT_RESULT","Desktop session identifier is already in use.");
    }

    /** Bounded synchronous bridge to the existing Copilot API contract. Queue and result live in
     * PostgreSQL, so multiple API processes do not need shared in-memory routing. Never invoke
     * within a caller transaction: the desktop must see the committed command while we wait. */
    public AgentResult invoke(UUID userId, UUID deviceId, String method, String path, Object body) {
        requireEnabled();
        if (!AgentProtocol.isAllowed(method,path)) throw new AuthException("INVALID_AGENT_COMMAND","Unsupported desktop action.");
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Desktop relay cannot wait inside a database transaction");
        }
        Device d=activeDevice(userId);
        if (d==null || !d.id().equals(deviceId) || !online(d)) throw new AuthException("BROWSER_AGENT_OFFLINE","The paired desktop is disconnected or revoked. Reconnect it; existing local sessions never switch to the cloud.");
        UUID id=UUID.randomUUID();
        byte[] payload=encode(body,aad(deviceId,id,"command"));
        Instant deadline=Instant.now().plus(COMMAND_TTL);
        jdbc.update("UPDATE browser_agent_commands SET state='EXPIRED',payload=NULL,result=NULL WHERE device_id=? AND expires_at<=now() AND state IN ('QUEUED','DELIVERED','COMPLETED')",deviceId);
        try {
            int inserted=jdbc.update("""
                INSERT INTO browser_agent_commands(id,device_id,method,path,state,payload,key_version,expires_at)
                SELECT ?,d.id,?,?,'QUEUED',?,?,? FROM browser_agent_devices d
                JOIN users u ON u.id=d.user_id WHERE d.id=? AND d.user_id=? AND d.revoked_at IS NULL AND u.deleted_at IS NULL
                """,id,method,path,payload,cipher.currentKeyVersion(),Timestamp.from(deadline),deviceId,userId);
            if (inserted!=1) throw new AuthException("BROWSER_AGENT_OFFLINE","The paired desktop was disconnected.");
        } catch (DuplicateKeyException busy) { throw new AuthException("BROWSER_AGENT_BUSY","The desktop is already processing another action. Refresh before retrying."); }
        try {
            while (Instant.now().isBefore(deadline)) {
                StoredResult result=jdbc.query("SELECT state,http_status,result,key_version FROM browser_agent_commands WHERE id=? AND device_id=?",
                    (rs,n)->new StoredResult(rs.getString("state"),(Integer)rs.getObject("http_status"),rs.getBytes("result"),rs.getInt("key_version")),id,deviceId).stream().findFirst().orElse(null);
                if (result==null || "EXPIRED".equals(result.state())) break;
                if ("COMPLETED".equals(result.state())) {
                    JsonNode response=decode(result.result(),result.keyVersion(),aad(deviceId,id,"result"));
                    return new AgentResult(result.status(),response);
                }
                Thread.sleep(500);
            }
        } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        finally {
            // A delivered command might still be executing. Never requeue it or automatically resubmit.
            jdbc.update("UPDATE browser_agent_commands SET state='EXPIRED', payload=NULL,result=NULL WHERE id=? AND device_id=?",id,deviceId);
        }
        throw new AuthException("BROWSER_AGENT_OUTCOME_UNKNOWN","The desktop did not return a result. Check the visible employer page before retrying; the action may have executed.");
    }

    private static String aad(UUID device,UUID command,String purpose) { return "browser-agent|"+device+"|"+command+"|"+purpose; }
    private byte[] encode(Object value,String aad) {
        if (value==null) return null;
        try {
            String json=mapper.writeValueAsString(value);
            if (json.length()>MAX_JSON_CHARS || json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>MAX_JSON_BYTES) throw new AuthException("AGENT_PAYLOAD_TOO_LARGE","Browser command exceeded the size limit.");
            return cipher.encrypt(json,aad);
        } catch (JsonProcessingException error) { throw new IllegalStateException("Cannot encode browser agent message"); }
    }
    private JsonNode decode(byte[] value,int keyVersion,String aad) {
        if (value==null) return null;
        try { return mapper.readTree(cipher.decrypt(value,keyVersion,aad)); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Cannot decode browser agent message"); }
    }
    @Scheduled(fixedDelay=60_000,initialDelay=60_000)
    public void purgeExpired() {
        jdbc.update("UPDATE browser_agent_commands SET state='EXPIRED',payload=NULL,result=NULL WHERE expires_at<=now() AND state<>'EXPIRED'");
        jdbc.update("DELETE FROM browser_agent_commands WHERE expires_at<now()-interval '1 day'");
        jdbc.update("DELETE FROM browser_agent_session_routes WHERE created_at<now()-interval '31 days'");
    }
}
