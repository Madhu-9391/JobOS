package com.jobos.aiprovider.dto;

/** The master privacy switch: when false, nothing is ever sent to a cloud provider. */
public record CloudSettingsResponse(boolean cloudEnabled) {
}
