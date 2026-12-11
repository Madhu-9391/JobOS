package com.jobos.auth.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;

@Configuration
@EnableConfigurationProperties(JobOsOAuthProperties.class)
public class OAuth2ClientConfiguration {

    @Bean
    public OAuthClientRegistrations oauthClientRegistrations(JobOsOAuthProperties properties) {
        properties.validate();
        List<ClientRegistration> registrations = new ArrayList<>();
        if (properties.getGoogle().isComplete()) registrations.add(google(properties.getGoogle()));
        if (properties.getGithub().isComplete()) registrations.add(github(properties.getGithub()));
        return new OAuthClientRegistrations(registrations);
    }

    @Bean
    public ClientRegistrationRepository clientRegistrationRepository(OAuthClientRegistrations registrations) {
        // Spring's InMemoryClientRegistrationRepository rejects an empty list. Empty is the
        // expected state for a local email/password-only installation, so use a small read-only
        // implementation that returns no registration until credentials have been configured.
        return new OptionalClientRegistrationRepository(registrations.values());
    }

    private ClientRegistration google(JobOsOAuthProperties.Provider provider) {
        return ClientRegistration.withRegistrationId("google")
                .clientId(provider.getClientId()).clientSecret(provider.getClientSecret())
                .clientAuthenticationMethod(org.springframework.security.oauth2.core.ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .scope("openid", "profile", "email")
                .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
                .tokenUri("https://oauth2.googleapis.com/token")
                .userInfoUri("https://openidconnect.googleapis.com/v1/userinfo")
                .userNameAttributeName("sub").clientName("Google").build();
    }

    private ClientRegistration github(JobOsOAuthProperties.Provider provider) {
        return ClientRegistration.withRegistrationId("github")
                .clientId(provider.getClientId()).clientSecret(provider.getClientSecret())
                .clientAuthenticationMethod(org.springframework.security.oauth2.core.ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .scope("read:user", "user:email")
                .authorizationUri("https://github.com/login/oauth/authorize")
                .tokenUri("https://github.com/login/oauth/access_token")
                .userInfoUri("https://api.github.com/user")
                .userNameAttributeName("id").clientName("GitHub").build();
    }

    public record OAuthClientRegistrations(List<ClientRegistration> values) {
        public boolean enabled() { return !values.isEmpty(); }
    }

    private static final class OptionalClientRegistrationRepository implements ClientRegistrationRepository {
        private final Map<String, ClientRegistration> registrations;

        private OptionalClientRegistrationRepository(List<ClientRegistration> registrations) {
            this.registrations = registrations.stream().collect(Collectors.toUnmodifiableMap(
                    ClientRegistration::getRegistrationId, Function.identity()));
        }

        @Override
        public ClientRegistration findByRegistrationId(String registrationId) {
            return registrations.get(registrationId);
        }
    }
}
