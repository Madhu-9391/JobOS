package com.jobos.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Optional OAuth credentials. Keeping these outside spring.security.oauth2 prevents blank
 * optional values from being interpreted as invalid registrations during Boot startup.
 */
@ConfigurationProperties(prefix = "jobos.oauth")
public class JobOsOAuthProperties {
    private Provider google = new Provider();
    private Provider github = new Provider();

    public Provider getGoogle() { return google; }
    public void setGoogle(Provider google) { this.google = google == null ? new Provider() : google; }
    public Provider getGithub() { return github; }
    public void setGithub(Provider github) { this.github = github == null ? new Provider() : github; }

    public boolean isEnabled() { return google.isComplete() || github.isComplete(); }

    public void validate() {
        validateProvider("Google", google);
        validateProvider("GitHub", github);
    }

    private void validateProvider(String name, Provider provider) {
        if (provider.hasEitherCredential() && !provider.isComplete()) {
            throw new IllegalStateException(name + " OAuth requires both client ID and client secret");
        }
    }

    public static class Provider {
        private String clientId = "";
        private String clientSecret = "";

        public String getClientId() { return clientId; }
        public void setClientId(String clientId) { this.clientId = clientId; }
        public String getClientSecret() { return clientSecret; }
        public void setClientSecret(String clientSecret) { this.clientSecret = clientSecret; }

        boolean hasEitherCredential() { return !blank(clientId) || !blank(clientSecret); }
        boolean isComplete() { return !blank(clientId) && !blank(clientSecret); }
        private static boolean blank(String value) { return value == null || value.isBlank(); }
    }
}
