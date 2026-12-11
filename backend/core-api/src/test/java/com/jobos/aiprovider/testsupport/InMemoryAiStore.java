package com.jobos.aiprovider.testsupport;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.aiprovider.entity.UserAiProvider;
import com.jobos.aiprovider.entity.UserAiRouting;
import com.jobos.aiprovider.repository.UserAiProviderRepository;
import com.jobos.aiprovider.repository.UserAiRoutingRepository;
import com.jobos.aiprovider.service.UserAiProviderService;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.common.audit.AuditService;
import com.jobos.common.crypto.AesGcmSecretCipher;
import com.jobos.common.crypto.SecretCipher;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * In-memory stand-ins for the repositories behind the provider service, built from dynamic
 * proxies so no mocking library is needed. One user, who starts with cloud use switched OFF.
 */
public final class InMemoryAiStore {

    public final UUID userId = UUID.randomUUID();
    public final User user = User.builder().id(userId).build();
    public final List<UserAiProvider> providers = new ArrayList<>();
    public final List<UserAiRouting> pins = new ArrayList<>();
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

    public UserAiProviderRepository providerRepository() {
        return proxy(UserAiProviderRepository.class, (p, m, a) -> switch (m.getName()) {
            case "save" -> {
                UserAiProvider entity = (UserAiProvider) a[0];
                if (entity.getId() == null) entity.setId(UUID.randomUUID());
                if (!providers.contains(entity)) providers.add(entity);
                yield entity;
            }
            case "findByUserIdOrderByCreatedAtAsc" -> providers.stream().filter(r -> r.getUserId().equals(a[0])).toList();
            case "findByIdAndUserId" -> providers.stream().filter(r -> r.getId().equals(a[0]) && r.getUserId().equals(a[1])).findFirst();
            case "findByUserIdAndProviderType" -> providers.stream().filter(r -> r.getUserId().equals(a[0]) && r.getProviderType() == a[1]).findFirst();
            case "delete" -> providers.remove(a[0]);
            case "deleteByUserId" -> providers.removeIf(r -> r.getUserId().equals(a[0]));
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    public UserAiRoutingRepository routingRepository() {
        return proxy(UserAiRoutingRepository.class, (p, m, a) -> switch (m.getName()) {
            case "save" -> {
                UserAiRouting entity = (UserAiRouting) a[0];
                if (entity.getId() == null) entity.setId(UUID.randomUUID());
                if (!pins.contains(entity)) pins.add(entity);
                yield entity;
            }
            case "delete" -> pins.remove(a[0]);
            case "findByUserId" -> pins.stream().filter(r -> r.getUserId().equals(a[0])).toList();
            case "findByUserIdAndTask" -> pins.stream().filter(r -> r.getUserId().equals(a[0]) && r.getTask() == a[1]).findFirst();
            case "deleteByUserId" -> pins.removeIf(r -> r.getUserId().equals(a[0]));
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    public UserRepository userRepository() {
        return proxy(UserRepository.class, (p, m, a) -> switch (m.getName()) {
            case "findById" -> a[0].equals(userId) ? Optional.of(user) : Optional.empty();
            case "save" -> a[0];
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    /** Records each event as "ACTION {metadata}" so tests can assert nothing sensitive was written. */
    public AuditService auditService(ObjectMapper mapper) {
        return new AuditService(null, mapper) {
            @Override
            public void record(UUID u, String action, Map<String, ?> metadata) {
                audit.add(action + " " + metadata);
            }
        };
    }

    public static AesGcmSecretCipher newCipher() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return new AesGcmSecretCipher(Base64.getEncoder().encodeToString(key));
    }

    public UserAiProviderService service(SecretCipher cipher, ObjectMapper mapper) {
        return new UserAiProviderService(providerRepository(), routingRepository(), cipher, auditService(mapper), userRepository());
    }
}
