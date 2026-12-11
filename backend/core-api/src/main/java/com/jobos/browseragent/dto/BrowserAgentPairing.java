package com.jobos.browseragent.dto;
import java.util.UUID;
public record BrowserAgentPairing(UUID deviceId, UUID userId, String token) { }
