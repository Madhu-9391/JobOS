package com.jobos.account.dto;

public record DeleteAccountRequest(
        String password // required for local accounts; ignored/optional for OAuth-only accounts
) {
}
