package com.jobos.beastmode;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.beastmode.controller.BeastModeController;
import com.jobos.beastmode.repository.BeastModeRunRepository;
import com.jobos.beastmode.service.BeastModeStartService;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BeastModeControllerTest {

    @Test
    void returnsPersistedSettingsInsteadOfFrontendDefaults() {
        UUID userId = UUID.randomUUID();
        UserRepository users = mock(UserRepository.class);
        Authentication authentication = mock(Authentication.class);
        User user = User.builder().id(userId).beastModeEnabled(true)
                .beastModeConfig(JsonNodeFactory.instance.objectNode()
                        .put("atsThreshold", 82)
                        .put("maxApplicationsPerDay", 12))
                .build();
        when(authentication.getPrincipal()).thenReturn(userId);
        when(users.findById(userId)).thenReturn(Optional.of(user));

        BeastModeController controller = new BeastModeController(
                users, mock(BeastModeStartService.class), mock(BeastModeRunRepository.class), new ObjectMapper());

        var response = controller.getConfig(authentication).getBody();
        assertEquals(true, response.enabled());
        assertEquals(82, response.atsThreshold());
        assertEquals(12, response.maxApplicationsPerDay());
    }

    @Test
    void missingLegacyConfigUsesDefaults() {
        UUID userId = UUID.randomUUID();
        UserRepository users = mock(UserRepository.class);
        Authentication authentication = mock(Authentication.class);
        User user = User.builder().id(userId).beastModeEnabled(false).beastModeConfig(null).build();
        when(authentication.getPrincipal()).thenReturn(userId);
        when(users.findById(userId)).thenReturn(Optional.of(user));

        BeastModeController controller = new BeastModeController(
                users, mock(BeastModeStartService.class), mock(BeastModeRunRepository.class), new ObjectMapper());

        var response = controller.getConfig(authentication).getBody();
        assertEquals(false, response.enabled());
        assertEquals(75, response.atsThreshold());
        assertEquals(5, response.maxApplicationsPerDay());
    }
}
