import { useEffect, useRef } from "react";
import { Client } from "@stomp/stompjs";
import SockJS from "sockjs-client";
import { useQueryClient } from "@tanstack/react-query";
import { useAuthStore } from "../store/authStore";

/**
 * Connects once per authenticated session. Authentication happens on the STOMP CONNECT frame
 * (see StompAuthChannelInterceptor server-side) rather than via a session cookie, matching
 * how the rest of the app is stateless-JWT rather than session-based.
 */
export function useNotificationSocket() {
  const accessToken = useAuthStore((s) => s.accessToken);
  const user = useAuthStore((s) => s.user);
  const queryClient = useQueryClient();
  const clientRef = useRef<Client | null>(null);

  useEffect(() => {
    if (!accessToken || !user) return;

    const apiBaseUrl = import.meta.env.VITE_API_BASE_URL ?? "http://localhost:8080";

    const client = new Client({
      webSocketFactory: () => new SockJS(`${apiBaseUrl}/ws`),
      connectHeaders: { Authorization: `Bearer ${accessToken}` },
      reconnectDelay: 5000,
      onConnect: () => {
        client.subscribe("/user/queue/notifications", () => {
          // Payload itself isn't rendered from the socket message directly — refetching
          // keeps a single source of truth (the REST list) instead of merging two data
          // shapes, at the cost of one extra request per notification. Fine at this volume.
          queryClient.invalidateQueries({ queryKey: ["notifications"] });
          queryClient.invalidateQueries({ queryKey: ["notifications-unread-count"] });
        });
      },
    });

    client.activate();
    clientRef.current = client;

    return () => {
      client.deactivate();
      clientRef.current = null;
    };
  }, [accessToken, user, queryClient]);
}
