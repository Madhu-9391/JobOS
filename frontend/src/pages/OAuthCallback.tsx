import { useEffect } from "react";
import { useNavigate } from "react-router-dom";
import { apiClient } from "../api/client";
import { useAuthStore } from "../store/authStore";

/**
 * Google/GitHub login redirects here with #access_token=... (a URL fragment, never a query
 * param, so it never reaches server access logs). We read it once, fetch the user profile
 * to populate the store, then clear the fragment from the address bar.
 */
export default function OAuthCallback() {
  const navigate = useNavigate();
  const setSession = useAuthStore((s) => s.setSession);

  useEffect(() => {
    const hash = new URLSearchParams(window.location.hash.slice(1));
    const accessToken = hash.get("access_token");

    if (!accessToken) {
      navigate("/login");
      return;
    }

    (async () => {
      try {
        // Temporarily set the token so the authenticated request below carries it,
        // then confirm it's valid by fetching the current user.
        useAuthStore.setState({ accessToken });
        const { data } = await apiClient.get("/api/auth/me");
        setSession(accessToken, data);
        window.history.replaceState(null, "", window.location.pathname);
        navigate("/dashboard");
      } catch {
        navigate("/login");
      }
    })();
  }, [navigate, setSession]);

  return (
    <div className="flex min-h-screen items-center justify-center bg-ink-950">
      <div className="h-8 w-8 animate-spin rounded-full border-2 border-signal-400 border-t-transparent" />
    </div>
  );
}
