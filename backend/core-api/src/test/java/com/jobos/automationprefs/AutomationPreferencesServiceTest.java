package com.jobos.automationprefs;

import com.jobos.application.repository.ApplicationEventRepository;
import com.jobos.automationprefs.entity.UserAutomationPreferences;
import com.jobos.automationprefs.repository.UserAutomationPreferencesRepository;
import com.jobos.automationprefs.service.AutomationPreferencesService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AutomationPreferencesServiceTest {

    @Test
    void autoSubmitIsOffByDefault() {
        UserAutomationPreferencesRepository preferences = mock(UserAutomationPreferencesRepository.class);
        ApplicationEventRepository events = mock(ApplicationEventRepository.class);
        UUID userId = UUID.randomUUID();
        when(preferences.findById(userId)).thenReturn(Optional.empty());

        AutomationPreferencesService service = new AutomationPreferencesService(preferences, events);

        assertFalse(service.mayAutoSubmit(userId, "Acme", "https://jobs.acme.com/apply"));
    }

    @Test
    void allowsMappedEmployerOnKnownAtsWhenExplicitlyEnabledAndBelowDailyCap() {
        UserAutomationPreferencesRepository preferences = mock(UserAutomationPreferencesRepository.class);
        ApplicationEventRepository events = mock(ApplicationEventRepository.class);
        UUID userId = UUID.randomUUID();
        UserAutomationPreferences saved = UserAutomationPreferences.builder()
                .userId(userId).autoSubmitApplications(true)
                .allowedAutoSubmitDomains("acme.com")
                .companyDomainMappings("Acme=acme.com")
                .maxAutoSubmissionsPerDay(5)
                .build();
        when(preferences.findById(userId)).thenReturn(Optional.of(saved));
        when(events.countAutomatedSubmissionsSince(
                org.mockito.ArgumentMatchers.eq(userId), org.mockito.ArgumentMatchers.any(Instant.class))).thenReturn(2L);

        AutomationPreferencesService service = new AutomationPreferencesService(preferences, events);

        assertTrue(service.mayAutoSubmit(userId, "Acme", "https://boards.greenhouse.io/acme/123"));
    }

    @Test
    void blocksUnmappedHostedAtsAndUnapprovedEmployerDomains() {
        UserAutomationPreferencesRepository preferences = mock(UserAutomationPreferencesRepository.class);
        ApplicationEventRepository events = mock(ApplicationEventRepository.class);
        UUID userId = UUID.randomUUID();
        UserAutomationPreferences saved = UserAutomationPreferences.builder()
                .userId(userId).autoSubmitApplications(true)
                .allowedAutoSubmitDomains("acme.com")
                .companyDomainMappings("")
                .maxAutoSubmissionsPerDay(5)
                .build();
        when(preferences.findById(userId)).thenReturn(Optional.of(saved));
        when(events.countAutomatedSubmissionsSince(
                org.mockito.ArgumentMatchers.eq(userId), org.mockito.ArgumentMatchers.any(Instant.class))).thenReturn(0L);

        AutomationPreferencesService service = new AutomationPreferencesService(preferences, events);

        assertFalse(service.mayAutoSubmit(userId, "Acme", "https://boards.greenhouse.io/acme/123"));
        assertFalse(service.mayAutoSubmit(userId, "Acme", "https://careers.other-company.com/apply"));
    }

    @Test
    void blocksSubmissionOnceDailyLimitHasBeenReached() {
        UserAutomationPreferencesRepository preferences = mock(UserAutomationPreferencesRepository.class);
        ApplicationEventRepository events = mock(ApplicationEventRepository.class);
        UUID userId = UUID.randomUUID();
        UserAutomationPreferences saved = UserAutomationPreferences.builder()
                .userId(userId).autoSubmitApplications(true)
                .allowedAutoSubmitDomains("acme.com")
                .maxAutoSubmissionsPerDay(2)
                .build();
        when(preferences.findById(userId)).thenReturn(Optional.of(saved));
        when(events.countAutomatedSubmissionsSince(
                org.mockito.ArgumentMatchers.eq(userId), org.mockito.ArgumentMatchers.any(Instant.class))).thenReturn(2L);

        AutomationPreferencesService service = new AutomationPreferencesService(preferences, events);

        assertFalse(service.mayAutoSubmit(userId, "Acme", "https://careers.acme.com/apply"));
    }
    @Test
    void serialReservationsCannotExceedDailyLimit() {
        UserAutomationPreferencesRepository preferences = mock(UserAutomationPreferencesRepository.class);
        ApplicationEventRepository events = mock(ApplicationEventRepository.class);
        UUID userId = UUID.randomUUID();
        UserAutomationPreferences saved = UserAutomationPreferences.builder()
                .userId(userId).autoSubmitApplications(true)
                .allowedAutoSubmitDomains("acme.com")
                .maxAutoSubmissionsPerDay(1)
                .build();
        when(preferences.findByUserIdForUpdate(userId)).thenReturn(Optional.of(saved));
        when(preferences.findById(userId)).thenReturn(Optional.of(saved));
        when(preferences.save(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(events.countAutomatedSubmissionsSince(
                org.mockito.ArgumentMatchers.eq(userId), org.mockito.ArgumentMatchers.any(Instant.class))).thenReturn(0L);

        AutomationPreferencesService service = new AutomationPreferencesService(preferences, events);

        assertTrue(service.reserveAutoSubmission(userId, "Acme", "https://careers.acme.com/apply"));
        assertFalse(service.reserveAutoSubmission(userId, "Acme", "https://careers.acme.com/apply"));
        org.junit.jupiter.api.Assertions.assertEquals(1, saved.getAutoSubmissionReservations());
    }

    @Test
    void releasesDailyReservationWhenBrowserConfirmsNoSubmitActionWasAttempted() {
        UserAutomationPreferencesRepository preferences = mock(UserAutomationPreferencesRepository.class);
        ApplicationEventRepository events = mock(ApplicationEventRepository.class);
        UUID userId = UUID.randomUUID();
        UserAutomationPreferences saved = UserAutomationPreferences.builder()
                .userId(userId).autoSubmitApplications(true).autoSubmissionReservedOn(java.time.LocalDate.now(java.time.ZoneOffset.UTC))
                .autoSubmissionReservations(1).maxAutoSubmissionsPerDay(2).build();
        when(preferences.findByUserIdForUpdate(userId)).thenReturn(Optional.of(saved));
        when(preferences.save(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> invocation.getArgument(0));

        AutomationPreferencesService service = new AutomationPreferencesService(preferences, events);
        service.releaseAutoSubmissionReservation(userId);

        org.junit.jupiter.api.Assertions.assertEquals(0, saved.getAutoSubmissionReservations());
    }

}
