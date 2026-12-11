package com.jobos.discovery.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.common.audit.AuditService;
import com.jobos.common.exception.AuthException;
import com.jobos.discovery.apify.ApifyClient;
import com.jobos.discovery.dto.CreateSourceRequest;
import com.jobos.discovery.dto.SourceResponse;
import com.jobos.discovery.dto.UpdateSourceRequest;
import com.jobos.discovery.entity.DiscoverySource;
import com.jobos.discovery.normalize.FieldMapping;
import com.jobos.discovery.repository.DiscoverySourceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A user's discovery sources. Owner-scoped, bounded, audited by what changed - and never able to carry a login. */
@Service
@RequiredArgsConstructor
public class DiscoverySourceService {

    public static final int MAX_SOURCES = 10;
    public static final int MAX_ENABLED_SOURCES = 5;
    public static final int DEFAULT_MAX_ITEMS = 50;
    public static final int MAX_ITEMS_CAP = 200;
    public static final int DEFAULT_INTERVAL_MINUTES = 1440;
    public static final int MIN_INTERVAL_MINUTES = 60;

    private final DiscoverySourceRepository sourceRepository;
    private final ApifyCredentialService credentialService;
    private final AuditService auditService;

    @Transactional(readOnly = true)
    public List<SourceResponse> list(UUID userId) {
        return sourceRepository.findByUserIdOrderByCreatedAtAsc(userId).stream().map(DiscoverySourceService::toResponse).toList();
    }

    /** The caller's own source, or SOURCE_NOT_FOUND - never anyone else's. */
    public DiscoverySource getOwned(UUID userId, UUID sourceId) {
        return sourceRepository.findByIdAndUserId(sourceId, userId)
                .orElseThrow(() -> new AuthException("SOURCE_NOT_FOUND", "Source not found"));
    }

    /** New sources start switched off: test one first, then turn it on. */
    @Transactional
    public SourceResponse create(UUID userId, CreateSourceRequest request) {
        String label = requireLabel(request.label());
        if (request.portal().needsAcknowledgement() && !request.acknowledged()) {
            throw portalAckRequired();
        }
        String actorId = requireActor(request.actorId());
        JsonNode input = ActorInputGuard.requireSafe(request.input());
        JsonNode mapping = FieldMapping.validated(request.fieldMapping());
        int maxItems = bounded(request.maxItems(), DEFAULT_MAX_ITEMS, 1, MAX_ITEMS_CAP, "INVALID_MAX_ITEMS",
                "Items per run must be between 1 and " + MAX_ITEMS_CAP + ".");
        int interval = bounded(request.intervalMinutes(), DEFAULT_INTERVAL_MINUTES, MIN_INTERVAL_MINUTES, Integer.MAX_VALUE,
                "INVALID_INTERVAL", "A source can run at most once an hour (60 minutes or more).");

        if (sourceRepository.countByUserId(userId) >= MAX_SOURCES) {
            throw new AuthException("TOO_MANY_SOURCES", "You can have at most " + MAX_SOURCES + " sources.");
        }
        if (sourceRepository.existsByUserIdAndLabel(userId, label)) {
            throw new AuthException("SOURCE_LABEL_EXISTS", "You already have a source called '" + label + "'.");
        }

        Instant now = Instant.now();
        DiscoverySource saved = sourceRepository.save(DiscoverySource.builder()
                .userId(userId).label(label).portal(request.portal()).actorId(actorId)
                .inputJson(input).fieldMapping(mapping).maxItems(maxItems).intervalMinutes(interval)
                .enabled(false).acknowledgedAt(request.acknowledged() ? now : null)
                .createdAt(now).updatedAt(now).build());
        auditService.record(userId, "DISCOVERY_SOURCE_ADDED", Map.of("portal", saved.getPortal().name()));
        return toResponse(saved);
    }

    @Transactional
    public SourceResponse update(UUID userId, UUID sourceId, UpdateSourceRequest request) {
        DiscoverySource source = getOwned(userId, sourceId);
        List<String> changed = new ArrayList<>();
        boolean definitionChanged = false;

        if (request.label() != null) {
            String label = requireLabel(request.label());
            if (!label.equals(source.getLabel()) && sourceRepository.existsByUserIdAndLabel(userId, label)) {
                throw new AuthException("SOURCE_LABEL_EXISTS", "You already have a source called '" + label + "'.");
            }
            source.setLabel(label);
            changed.add("label");
        }
        if (request.actorId() != null) {
            source.setActorId(requireActor(request.actorId()));
            changed.add("actorId");
            definitionChanged = true;
        }
        if (request.input() != null) {
            source.setInputJson(ActorInputGuard.requireSafe(request.input()));
            changed.add("input");
            definitionChanged = true;
        }
        if (request.fieldMapping() != null) {
            source.setFieldMapping(FieldMapping.validated(request.fieldMapping()));
            changed.add("fieldMapping");
            definitionChanged = true;
        }
        if (request.maxItems() != null) {
            source.setMaxItems(bounded(request.maxItems(), DEFAULT_MAX_ITEMS, 1, MAX_ITEMS_CAP, "INVALID_MAX_ITEMS",
                    "Items per run must be between 1 and " + MAX_ITEMS_CAP + "."));
            changed.add("maxItems");
        }
        if (request.intervalMinutes() != null) {
            source.setIntervalMinutes(bounded(request.intervalMinutes(), DEFAULT_INTERVAL_MINUTES, MIN_INTERVAL_MINUTES, Integer.MAX_VALUE,
                    "INVALID_INTERVAL", "A source can run at most once an hour (60 minutes or more)."));
            changed.add("intervalMinutes");
        }
        if (Boolean.TRUE.equals(request.acknowledged()) && source.getAcknowledgedAt() == null) {
            source.setAcknowledgedAt(Instant.now());
            changed.add("acknowledged");
        }
        if (definitionChanged) {
            // A different actor or input is a different source: it has to be tested again before it runs.
            source.setPreviewedAt(null);
            source.setEnabled(false);
        }
        if (request.enabled() != null && request.enabled() != source.isEnabled()) {
            if (request.enabled()) {
                requireCanEnable(userId, source);
            }
            source.setEnabled(request.enabled());
            changed.add("enabled");
        }
        if (changed.isEmpty()) {
            return toResponse(source);
        }

        source.setUpdatedAt(Instant.now());
        DiscoverySource saved = sourceRepository.save(source);
        auditService.record(userId, "DISCOVERY_SOURCE_UPDATED", Map.of("portal", saved.getPortal().name(), "changed", changed));
        return toResponse(saved);
    }

    @Transactional
    public void delete(UUID userId, UUID sourceId) {
        DiscoverySource source = getOwned(userId, sourceId);
        sourceRepository.delete(source);
        auditService.record(userId, "DISCOVERY_SOURCE_REMOVED", Map.of("portal", source.getPortal().name()));
    }

    /** A source can only run on the user's own Apify account, with the portal acknowledgement on file, within the cap. */
    private void requireCanEnable(UUID userId, DiscoverySource source) {
        if (!credentialService.isConnected(userId)) {
            throw new AuthException("APIFY_NOT_CONNECTED", "Connect your own Apify account before turning a source on.");
        }
        if (source.getPortal().needsAcknowledgement() && source.getAcknowledgedAt() == null) {
            throw portalAckRequired();
        }
        if (source.getPreviewedAt() == null) {
            throw new AuthException("SOURCE_PREVIEW_REQUIRED", "Run a successful preview and verify the field mapping before enabling this source.");
        }
        if (sourceRepository.countByUserIdAndEnabledTrue(userId) >= MAX_ENABLED_SOURCES) {
            throw new AuthException("TOO_MANY_ENABLED_SOURCES", "At most " + MAX_ENABLED_SOURCES + " sources can be on at once.");
        }
    }

    private static AuthException portalAckRequired() {
        return new AuthException("PORTAL_ACK_REQUIRED", "This portal's terms prohibit automated collection. Confirm you want to collect "
                + "from it through your own Apify account (you accept responsibility for that) to continue.");
    }

    private static String requireLabel(String raw) {
        String label = raw == null ? "" : raw.trim();
        if (label.isEmpty() || label.length() > 100) {
            throw new AuthException("INVALID_SOURCE_LABEL", "Give the source a name of up to 100 characters.");
        }
        return label;
    }

    private static String requireActor(String raw) {
        try {
            return ApifyClient.normalizeActorId(raw);
        } catch (IllegalArgumentException e) {
            throw new AuthException("INVALID_ACTOR_ID", "That isn't a valid Apify actor id. Use the form username/actor-name from the Apify Store.");
        }
    }

    private static int bounded(Integer value, int fallback, int min, int max, String code, String message) {
        int v = value == null ? fallback : value;
        if (v < min || v > max) {
            throw new AuthException(code, message);
        }
        return v;
    }

    private static SourceResponse toResponse(DiscoverySource s) {
        return new SourceResponse(s.getId(), s.getLabel(), s.getPortal(), s.getActorId(), s.getInputJson(), s.getFieldMapping(),
                s.getMaxItems(), s.getIntervalMinutes(), s.isEnabled(), s.getAcknowledgedAt(), s.getPreviewedAt(),
                s.getLastRunAt(), s.getLastRunStatus(), s.getCreatedAt());
    }
}
