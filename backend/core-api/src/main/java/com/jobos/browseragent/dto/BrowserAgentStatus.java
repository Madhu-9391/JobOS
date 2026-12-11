package com.jobos.browseragent.dto;
import java.time.Instant;
import java.util.UUID;
public record BrowserAgentStatus(boolean enabled, boolean paired, boolean online, UUID deviceId, String label, Instant lastSeenAt) { }
