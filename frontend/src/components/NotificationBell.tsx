import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "react-router-dom";
import {
  fetchNotifications, fetchUnreadCount, markNotificationRead, markAllNotificationsRead,
} from "../api/notifications";
import { apiErrorMessage } from "../api/errors";

export function NotificationBell() {
  const [open, setOpen] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  const [markingAll, setMarkingAll] = useState(false);
  const [markingId, setMarkingId] = useState<string | null>(null);
  const queryClient = useQueryClient();
  const navigate = useNavigate();

  const { data: unreadCount, isError: unreadCountError } = useQuery({
    queryKey: ["notifications-unread-count"],
    queryFn: fetchUnreadCount,
    refetchInterval: 60_000, // fallback poll in case the WebSocket push was missed
  });

  const { data: notifications, isLoading, isError, error, refetch } = useQuery({
    queryKey: ["notifications"],
    queryFn: fetchNotifications,
    enabled: open,
  });

  async function handleOpenNotification(id: string, linkPath: string | null) {
    setActionError(null);
    setMarkingId(id);
    try {
      await markNotificationRead(id);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["notifications"] }),
        queryClient.invalidateQueries({ queryKey: ["notifications-unread-count"] }),
      ]);
      if (linkPath) navigate(linkPath);
    } catch (failure) {
      setActionError(apiErrorMessage(failure, "This notification could not be marked as read. Please retry."));
    } finally {
      setMarkingId(null);
    }
  }

  async function handleMarkAllRead() {
    setActionError(null);
    setMarkingAll(true);
    try {
      await markAllNotificationsRead();
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["notifications"] }),
        queryClient.invalidateQueries({ queryKey: ["notifications-unread-count"] }),
      ]);
    } catch (failure) {
      setActionError(apiErrorMessage(failure, "Notifications could not be marked as read. Please retry."));
    } finally {
      setMarkingAll(false);
    }
  }

  return (
    <div className="relative">
      <button
        onClick={() => setOpen(!open)}
        className="relative text-mist-300 hover:text-mist-100"
        aria-label={unreadCountError ? "Notifications, unread count unavailable" : "Notifications"}
        aria-expanded={open}
        title={unreadCountError ? "Unread notification count unavailable" : "Notifications"}
      >
        🔔
        {unreadCountError && <span aria-hidden="true" className="absolute -top-1 -right-1 h-2 w-2 rounded-full bg-rose-400" />}
        {!!unreadCount && unreadCount > 0 && (
          <span className="absolute -top-1 -right-1 flex h-4 w-4 items-center justify-center rounded-full bg-signal-400 text-[10px] font-bold text-ink-950">
            {unreadCount > 9 ? "9+" : unreadCount}
          </span>
        )}
      </button>

      {open && (
        <div className="absolute right-0 mt-2 w-80 rounded-lg border border-ink-700 bg-ink-900 shadow-xl z-50">
          <div className="flex items-center justify-between px-3 py-2 border-b border-ink-700">
            <span className="text-xs font-semibold text-mist-300 uppercase tracking-wide">Notifications</span>
            <button
              type="button"
              onClick={handleMarkAllRead}
              disabled={markingAll || isLoading || isError || !notifications?.some((item) => !item.isRead)}
              className="text-xs text-signal-400 hover:text-signal-500 disabled:cursor-not-allowed disabled:opacity-50"
            >
              {markingAll ? "Updating…" : "Mark all read"}
            </button>
          </div>
          <div className="max-h-96 overflow-y-auto">
            {actionError && <p className="m-2 rounded-md border border-rose-500/30 bg-rose-500/5 px-3 py-2 text-xs text-rose-300" role="alert">{actionError}</p>}
            {isLoading && <p className="px-3 py-4 text-xs text-mist-300 text-center">Loading notifications…</p>}
            {isError && <div className="px-3 py-4 text-center"><p className="text-xs text-rose-300" role="alert">{apiErrorMessage(error, "Notifications could not be loaded.")}</p><button type="button" onClick={() => refetch()} className="mt-2 text-xs text-signal-400 underline">Retry</button></div>}
            {!isLoading && !isError && notifications?.length === 0 && (
              <p className="px-3 py-4 text-xs text-mist-300 text-center">No notifications yet.</p>
            )}
            {!isLoading && !isError && notifications?.map((n) => (
              <button
                key={n.id}
                type="button"
                disabled={markingId === n.id}
                onClick={() => handleOpenNotification(n.id, n.linkPath)}
                className={`block w-full text-left px-3 py-2.5 border-b border-ink-800 hover:bg-ink-800 disabled:cursor-wait ${
                  n.isRead ? "opacity-60" : ""
                }`}
              >
                <p className="text-xs font-medium text-mist-100">{n.title}</p>
                {n.body && <p className="text-xs text-mist-300 mt-0.5">{n.body}</p>}
                <p className="text-[10px] text-mist-300 mt-1">{new Date(n.createdAt).toLocaleString()}</p>
              </button>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}
