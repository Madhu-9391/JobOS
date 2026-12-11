package com.jobos.discovery;

import com.jobos.discovery.apify.ApifyClient;
import com.jobos.discovery.properties.ApifyProperties;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Guards a rule rather than a behaviour: the platform has NO Apify key. Every user connects their own and pays for
 * their own runs. These fail if someone later adds a server-wide token - as a setting, a config entry, an
 * environment variable, or a client method that does not need a caller's token.
 */
class NoSharedApifyKeyTest {

    private static final Pattern CREDENTIAL_NAME = Pattern.compile("(?i).*(token|key|secret|password).*");
    private static final Pattern SHARED_KEY_CONFIG = Pattern.compile("(?i)apify[_.-]?(api[_.-]?)?(token|key)");

    @Test
    void theApifySettingsClassHasNoCredentialField() {
        for (Field field : ApifyProperties.class.getDeclaredFields()) {
            assertFalse(CREDENTIAL_NAME.matcher(field.getName()).matches(), "ApifyProperties must not hold a credential, found: " + field.getName());
        }
    }

    @Test
    void everyApifyClientCallTakesTheCallersTokenAsItsFirstArgument() {
        for (Method method : ApifyClient.class.getDeclaredMethods()) {
            if (!Modifier.isPublic(method.getModifiers()) || Modifier.isStatic(method.getModifiers())) continue;
            assertTrue(method.getParameterCount() > 0 && method.getParameterTypes()[0] == String.class,
                    "ApifyClient." + method.getName() + " must take the caller's token as its first argument - the client holds no credential of its own");
        }
    }

    @Test
    void noConfigurationFileDeclaresAServerWideApifyKey() throws IOException {
        Path root = repositoryRoot();
        boolean moduleRoot = Files.exists(root.resolve("src/main/resources/application.yml"));
        List<Path> files = List.of(
                root.resolve(moduleRoot ? "src/main/resources/application.yml" : "backend/core-api/src/main/resources/application.yml"),
                root.resolve(moduleRoot ? "docker-compose.yml" : "docker-compose.yml"),
                root.resolve(moduleRoot ? "docker-compose.prod.yml" : "docker-compose.prod.yml"),
                root.resolve(moduleRoot ? ".env.example" : ".env.example"));
        for (Path file : files) {
            if (!Files.exists(file)) continue;
            for (String line : Files.readAllLines(file)) {
                if (line.trim().startsWith("#")) continue;   // comments may explain the rule
                assertFalse(SHARED_KEY_CONFIG.matcher(line).find(), file.getFileName() + " must not declare a shared Apify key: " + line);
            }
        }
        assertTrue(Files.exists(files.get(0)), "could not find application.yml - run the tests from inside the repository");
    }

    private static Path repositoryRoot() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        Path moduleRoot = null;
        while (dir != null) {
            if (Files.exists(dir.resolve("docker-compose.yml")) && Files.exists(dir.resolve("backend"))) {
                return dir;
            }
            if (moduleRoot == null && Files.exists(dir.resolve("src/main/resources/application.yml"))) {
                moduleRoot = dir;
            }
            dir = dir.getParent();
        }
        dir = moduleRoot;
        assertNotNull(dir, "could not locate the repository root from " + System.getProperty("user.dir"));
        return dir;
    }
}
