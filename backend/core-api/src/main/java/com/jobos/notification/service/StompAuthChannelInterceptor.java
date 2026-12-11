package com.jobos.notification.service;

import com.jobos.auth.security.JwtService;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

import java.security.Principal;

/**
 * The rest of JobOS authenticates via a JWT Bearer header on plain HTTP requests (see
 * JwtAuthFilter). WebSocket's handshake is a plain HTTP upgrade too, but the STOMP protocol
 * layered on top has its own CONNECT frame with its own headers — so this does the equivalent
 * of JwtAuthFilter, just for the STOMP CONNECT frame's "Authorization" header instead of an
 * HTTP request header. No sessions, no cookies, same JWT validation logic either way.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private final JwtService jwtService;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);

        if (accessor != null && StompCommand.CONNECT.equals(accessor.getCommand())) {
            String authHeader = accessor.getFirstNativeHeader("Authorization");

            if (authHeader != null && authHeader.startsWith("Bearer ")) {
                String token = authHeader.substring(7);
                try {
                    Claims claims = jwtService.parseAndValidate(token);
                    String userId = claims.getSubject();
                    accessor.setUser((Principal) () -> userId);
                } catch (Exception e) {
                    log.warn("WebSocket CONNECT rejected — invalid JWT: {}", e.getMessage());
                    // Leaving the user unset here means convertAndSendToUser() later has no
                    // destination for this connection — effectively unauthenticated and unable
                    // to receive anything, rather than throwing and breaking the handshake.
                }
            }
        }

        return message;
    }
}
