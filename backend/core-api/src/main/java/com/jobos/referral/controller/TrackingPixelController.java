package com.jobos.referral.controller;

import com.jobos.referral.service.ReferralEmailService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Base64;
import java.util.UUID;

/**
 * A 1x1 transparent PNG. This endpoint is deliberately public (see SecurityConfig's
 * PUBLIC_ENDPOINTS) — it's not the JobOS user hitting it, it's the referral recipient's email
 * client silently loading an embedded image, which is how "email opened" detection has always
 * worked (no JS, no cookies, just an image request against a unique per-email URL).
 */
@RestController
@RequestMapping("/api/track")
@RequiredArgsConstructor
public class TrackingPixelController {

    // A valid, minimal 1x1 transparent PNG, base64-encoded.
    private static final byte[] TRANSPARENT_PIXEL = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");

    private final ReferralEmailService referralEmailService;

    @GetMapping(value = "/pixel/{trackingPixelId}.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> trackOpen(@PathVariable UUID trackingPixelId) {
        referralEmailService.recordOpen(trackingPixelId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store, no-cache, must-revalidate")
                .body(TRANSPARENT_PIXEL);
    }
}
