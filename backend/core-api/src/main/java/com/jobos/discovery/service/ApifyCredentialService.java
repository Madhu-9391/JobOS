package com.jobos.discovery.service;

import com.jobos.common.audit.AuditService;
import com.jobos.common.crypto.SecretCipher;
import com.jobos.common.exception.AuthException;
import com.jobos.common.ratelimit.RateLimiter;
import com.jobos.discovery.apify.ApifyClient;
import com.jobos.discovery.apify.ApifyException;
import com.jobos.discovery.dto.ApifyStatusResponse;
import com.jobos.discovery.entity.ApifyCredential;
import com.jobos.discovery.entity.DiscoverySource;
import com.jobos.discovery.repository.ApifyCredentialRepository;
import com.jobos.discovery.repository.DiscoverySourceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Each user connects THEIR OWN Apify account. The platform has no Apify key of its own - there is no property,
 * environment variable or fallback for one - so every run is made with, and billed to, the token of the user
 * the source belongs to, and a user who has not connected one simply cannot enable a source.
 *
 * The token is encrypted with the same AES-GCM cipher as AI provider keys, bound to the user (additional
 * authenticated data "userId|APIFY") so a ciphertext copied to another user's row will not decrypt.
 */
@Service
@RequiredArgsConstructor
public class ApifyCredentialService {

    /** Connecting probes a token against Apify, so it is limited per user per hour. */
    public static final int MAX_CONNECT_ATTEMPTS_PER_HOUR = 10;
    public static final int MAX_ACTOR_INSPECTIONS_PER_MINUTE = 30;
    private static final Pattern TOKEN_CHARS = Pattern.compile("[\\x21-\\x7E]{8,256}");

    private final ApifyCredentialRepository credentialRepository;
    private final DiscoverySourceRepository sourceRepository;
    private final ApifyClient apifyClient;
    private final SecretCipher secretCipher;
    private final AuditService auditService;
    private final RateLimiter rateLimiter;

    @Transactional(readOnly = true)
    public ApifyStatusResponse status(UUID userId) {
        return credentialRepository.findById(userId)
                .map(c -> new ApifyStatusResponse(true, c.getTokenLast4(), c.getApifyUsername()))
                .orElse(new ApifyStatusResponse(false, null, null));
    }

    @Transactional(readOnly = true)
    public boolean isConnected(UUID userId) {
        return credentialRepository.existsById(userId);
    }

    /**
     * Checks the token with Apify first - a bad token is refused immediately - then stores it encrypted. Not
     * transactional on purpose: no database transaction is held open during the network call.
     */
    public ApifyStatusResponse connect(UUID userId, String rawToken) {
        String token = rawToken == null ? "" : rawToken.trim();
        if (!TOKEN_CHARS.matcher(token).matches()) {
            throw new AuthException("INVALID_APIFY_TOKEN", "That doesn't look like an Apify API token.");
        }
        if (!rateLimiter.tryAcquire("apify_connect:" + userId, MAX_CONNECT_ATTEMPTS_PER_HOUR, Duration.ofHours(1))) {
            throw new AuthException("TOO_MANY_ATTEMPTS", "You've tried connecting several times in the last hour - please wait a while.");
        }

        String username;
        try {
            username = apifyClient.whoAmI(token);
        } catch (ApifyException e) {
            if (e.getKind() == ApifyException.Kind.UNREACHABLE || e.getKind() == ApifyException.Kind.TIMEOUT
                    || e.getKind() == ApifyException.Kind.PROVIDER_ERROR) {
                throw new AuthException("APIFY_UNAVAILABLE", "Couldn't reach Apify to check the token - please try again in a moment.");
            }
            throw new AuthException("APIFY_TOKEN_REJECTED",
                    "Apify rejected that token. Copy an API token from Settings -> API & Integrations in the Apify console.");
        }

        Instant now = Instant.now();
        Optional<ApifyCredential> existing = credentialRepository.findById(userId);
        ApifyCredential credential = existing.orElseGet(() -> ApifyCredential.builder().userId(userId).createdAt(now).build());
        credential.setEncryptedToken(secretCipher.encrypt(token, aad(userId)));
        credential.setKeyVersion(secretCipher.currentKeyVersion());
        credential.setTokenLast4(token.substring(token.length() - 4));
        credential.setApifyUsername(username);
        credential.setUpdatedAt(now);
        credentialRepository.save(credential);

        auditService.record(userId, "APIFY_CONNECTED", Map.of("replaced", existing.isPresent()));
        return new ApifyStatusResponse(true, credential.getTokenLast4(), username);
    }

    public ApifyClient.FallbackBuild provisionFallback(UUID userId) {
        if (!rateLimiter.tryAcquire("apify_fallback:" + userId, 1, Duration.ofSeconds(10))) {
            throw new AuthException("TOO_MANY_ATTEMPTS", "Wait a few seconds before provisioning the actor again.");
        }
        return apifyClient.ensureFallback(token(userId));
    }

    public String fallbackBuildStatus(UUID userId, String buildId) {
        return apifyClient.buildStatus(token(userId), buildId);
    }

    /** Searches public Store Actors using only the authenticated user's own connected credential. */
    public java.util.List<ApifyClient.ApifyActorStoreResult> searchStore(UUID userId, String query, int limit) {
        String token = token(userId);
        if (!rateLimiter.tryAcquire("apify_actor_search:" + userId, 20, Duration.ofMinutes(1))) {
            throw new AuthException("TOO_MANY_ATTEMPTS", "You've searched Apify Store several times recently. Wait a minute and try again.");
        }
        try {
            return apifyClient.searchStore(token, query, limit);
        } catch (IllegalArgumentException e) {
            throw new AuthException("APIFY_INVALID_SEARCH", "Enter at least two characters to search Apify Store.");
        } catch (ApifyException e) {
            throw switch (e.getKind()) {
                case AUTH -> new AuthException("APIFY_TOKEN_REJECTED", "Apify rejected the connected token. Reconnect your Apify account.");
                case QUOTA -> new AuthException("APIFY_QUOTA_OR_RATE_LIMIT", "Apify rate-limited this search or your account has insufficient credit.");
                case TIMEOUT -> new AuthException("APIFY_TIMEOUT", "Apify Store search took too long. Try again.");
                case UNREACHABLE, PROVIDER_ERROR -> new AuthException("APIFY_UNAVAILABLE", "Apify Store is temporarily unavailable. Try again shortly.");
                case NOT_FOUND, INVALID_REQUEST, BAD_RESPONSE -> new AuthException("APIFY_STORE_SEARCH_FAILED", "Apify Store could not return search results. Try another query.");
            };
        }
    }

    /** Inspects one Actor using only the authenticated user's own connected Apify credential. */
    public com.jobos.discovery.apify.ApifyClient.ApifyActorInspection inspectActor(UUID userId, String actorId) {
        String token = token(userId);
        if (!rateLimiter.tryAcquire("apify_actor_inspect:" + userId, MAX_ACTOR_INSPECTIONS_PER_MINUTE, Duration.ofMinutes(1))) {
            throw new AuthException("APIFY_INSPECTION_RATE_LIMITED", "You've inspected several Actors recently. Wait a minute and try again.");
        }
        try {
            return apifyClient.inspectActor(token, actorId);
        } catch (IllegalArgumentException e) {
            throw new AuthException("INVALID_ACTOR_ID", "Use an Apify Store URL or an Actor identifier such as username/actor-name.");
        } catch (ApifyException e) {
            throw switch (e.getKind()) {
                case AUTH -> new AuthException("APIFY_TOKEN_REJECTED", "Apify rejected the connected token. Reconnect your Apify account.");
                case NOT_FOUND -> new AuthException("APIFY_ACTOR_NOT_FOUND", "That Actor could not be found or is not accessible to your Apify account.");
                case QUOTA -> new AuthException("APIFY_QUOTA_OR_RATE_LIMIT", "Apify rate-limited this request or your account has insufficient credit.");
                case TIMEOUT -> new AuthException("APIFY_TIMEOUT", "Apify took too long to inspect this Actor. Try again.");
                case UNREACHABLE, PROVIDER_ERROR -> new AuthException("APIFY_UNAVAILABLE", "Apify is temporarily unavailable. Try again shortly.");
                case INVALID_REQUEST -> new AuthException("APIFY_INVALID_ACTOR", "Check the Actor URL or owner/name identifier.");
                case BAD_RESPONSE -> new AuthException("APIFY_BAD_RESPONSE", "Apify returned incomplete Actor information. You can still configure input manually.");
            };
        }
    }

    /** Removes the token and switches off every source of this user - none of them can run without it. */
    @Transactional
    public void disconnect(UUID userId) {
        Optional<ApifyCredential> existing = credentialRepository.findById(userId);
        if (existing.isEmpty()) {
            return;
        }
        credentialRepository.delete(existing.get());
        for (DiscoverySource source : sourceRepository.findByUserIdOrderByCreatedAtAsc(userId)) {
            if (source.isEnabled()) {
                source.setEnabled(false);
                source.setUpdatedAt(Instant.now());
                sourceRepository.save(source);
            }
        }
        auditService.record(userId, "APIFY_DISCONNECTED", Map.of());
    }

    /**
     * The one place a token is decrypted - and only ever THIS user's. Callers hold the plaintext for the length
     * of one call and never store or log it.
     */
    public String token(UUID userId) {
        ApifyCredential credential = credentialRepository.findById(userId)
                .orElseThrow(() -> new AuthException("APIFY_NOT_CONNECTED", "Connect your own Apify account first."));
        return secretCipher.decrypt(credential.getEncryptedToken(), credential.getKeyVersion(), aad(userId));
    }

    static String aad(UUID userId) {
        return userId + "|APIFY";
    }
}
