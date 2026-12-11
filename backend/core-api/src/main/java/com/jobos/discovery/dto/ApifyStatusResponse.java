package com.jobos.discovery.dto;

/** Whether this user has connected their own Apify account. There is deliberately no field for the token itself. */
public record ApifyStatusResponse(boolean connected, String tokenLast4, String username) {
}
