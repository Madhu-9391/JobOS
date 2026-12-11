package com.jobos.auth.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

class OAuth2ClientConfigurationTest {
    private final OAuth2ClientConfiguration configuration = new OAuth2ClientConfiguration();

    @Test
    void emptyOptionalCredentialsDoNotCreateOrBreakOAuthRegistrations() {
        JobOsOAuthProperties properties = new JobOsOAuthProperties();

        OAuth2ClientConfiguration.OAuthClientRegistrations registrations =
                assertDoesNotThrow(() -> configuration.oauthClientRegistrations(properties));
        ClientRegistrationRepository repository = configuration.clientRegistrationRepository(registrations);

        assertFalse(registrations.enabled());
        assertNull(repository.findByRegistrationId("google"));
        assertNull(repository.findByRegistrationId("github"));
    }

    @Test
    void completeGoogleCredentialsCreateOnlyTheGoogleRegistration() {
        JobOsOAuthProperties properties = new JobOsOAuthProperties();
        properties.getGoogle().setClientId("google-client-id");
        properties.getGoogle().setClientSecret("google-client-secret");

        OAuth2ClientConfiguration.OAuthClientRegistrations registrations =
                configuration.oauthClientRegistrations(properties);
        ClientRegistrationRepository repository = configuration.clientRegistrationRepository(registrations);

        assertTrue(registrations.enabled());
        assertTrue(repository.findByRegistrationId("google") != null);
        assertNull(repository.findByRegistrationId("github"));
    }

    @Test
    void partialProviderConfigurationFailsFastWithAnActionableError() {
        JobOsOAuthProperties properties = new JobOsOAuthProperties();
        properties.getGithub().setClientId("github-client-id");

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> configuration.oauthClientRegistrations(properties));

        assertTrue(error.getMessage().contains("GitHub OAuth requires both"));
    }
}
