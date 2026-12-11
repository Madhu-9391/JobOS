package com.jobos.discovery.testsupport;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.common.audit.AuditService;
import com.jobos.discovery.entity.ApifyCredential;
import com.jobos.discovery.entity.DiscoveryRun;
import com.jobos.discovery.entity.DiscoverySource;
import com.jobos.discovery.repository.ApifyCredentialRepository;
import com.jobos.discovery.repository.DiscoveryRunRepository;
import com.jobos.discovery.repository.DiscoverySourceRepository;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** In-memory repositories (dynamic proxies, no mocking library) for the discovery tests. */
public final class InMemoryDiscoveryStore {

    public final Map<UUID, ApifyCredential> credentials = new LinkedHashMap<>();
    public final List<DiscoverySource> sources = new ArrayList<>();
    public final List<DiscoveryRun> runs = new ArrayList<>();
    public final List<String> audit = new ArrayList<>();

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> switch (m.getName()) {
            case "toString" -> type.getSimpleName() + "(in-memory)";
            case "hashCode" -> 0;
            case "equals" -> p == a[0];
            default -> handler.invoke(p, m, a);
        });
    }

    public ApifyCredentialRepository credentialRepository() {
        return proxy(ApifyCredentialRepository.class, (p, m, a) -> switch (m.getName()) {
            case "save" -> {
                ApifyCredential entity = (ApifyCredential) a[0];
                credentials.put(entity.getUserId(), entity);
                yield entity;
            }
            case "findById" -> Optional.ofNullable(credentials.get(a[0]));
            case "existsById" -> credentials.containsKey(a[0]);
            case "delete" -> credentials.remove(((ApifyCredential) a[0]).getUserId());
            case "deleteById" -> credentials.remove(a[0]);
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    public DiscoverySourceRepository sourceRepository() {
        return proxy(DiscoverySourceRepository.class, (p, m, a) -> switch (m.getName()) {
            case "save" -> {
                DiscoverySource entity = (DiscoverySource) a[0];
                if (entity.getId() == null) entity.setId(UUID.randomUUID());
                if (!sources.contains(entity)) sources.add(entity);
                yield entity;
            }
            case "findByUserIdOrderByCreatedAtAsc" -> sources.stream().filter(s -> s.getUserId().equals(a[0])).toList();
            case "findByIdAndUserId" -> sources.stream().filter(s -> s.getId().equals(a[0]) && s.getUserId().equals(a[1])).findFirst();
            case "countByUserId" -> sources.stream().filter(s -> s.getUserId().equals(a[0])).count();
            case "countByUserIdAndEnabledTrue" -> sources.stream().filter(s -> s.getUserId().equals(a[0]) && s.isEnabled()).count();
            case "existsByUserIdAndLabel" -> sources.stream().anyMatch(s -> s.getUserId().equals(a[0]) && s.getLabel().equals(a[1]));
            case "delete" -> sources.remove(a[0]);
            case "deleteByUserId" -> sources.removeIf(s -> s.getUserId().equals(a[0]));
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    public DiscoveryRunRepository runRepository() {
        return proxy(DiscoveryRunRepository.class, (p, m, a) -> switch (m.getName()) {
            case "save" -> {
                DiscoveryRun entity = (DiscoveryRun) a[0];
                if (entity.getId() == null) entity.setId(UUID.randomUUID());
                if (!runs.contains(entity)) runs.add(entity);
                yield entity;
            }
            case "countByUserId" -> runs.stream().filter(r -> r.getUserId().equals(a[0])).count();
            case "deleteByUserId" -> runs.removeIf(r -> r.getUserId().equals(a[0]));
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    /** Records each event as "ACTION {metadata}" so tests can assert nothing sensitive was written. */
    public AuditService auditService(ObjectMapper mapper) {
        return new AuditService(null, mapper) {
            @Override
            public void record(UUID userId, String action, Map<String, ?> metadata) {
                audit.add(action + " " + metadata);
            }
        };
    }
}
