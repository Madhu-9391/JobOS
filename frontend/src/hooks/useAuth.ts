import { useMutation } from "@tanstack/react-query";
import { useNavigate } from "react-router-dom";
import { loginRequest, logoutRequest, registerRequest } from "../api/auth";
import { useAuthStore } from "../store/authStore";
import { apiErrorMessage } from "../api/errors";

export function useAuth() {
  const navigate = useNavigate();
  const setSession = useAuthStore((s) => s.setSession);
  const clearSession = useAuthStore((s) => s.clearSession);
  const user = useAuthStore((s) => s.user);
  const isInitializing = useAuthStore((s) => s.isInitializing);

  const loginMutation = useMutation({
    mutationFn: loginRequest,
    onSuccess: (data) => {
      setSession(data.accessToken, data.user);
      navigate("/dashboard");
    },
  });

  const registerMutation = useMutation({
    mutationFn: registerRequest,
    onSuccess: (data) => {
      setSession(data.accessToken, data.user);
      navigate("/dashboard");
    },
  });

  const logoutMutation = useMutation({
    mutationFn: logoutRequest,
    onSettled: () => {
      clearSession();
      navigate("/login");
    },
  });

  return {
    user,
    isAuthenticated: !!user,
    isInitializing,
    login: loginMutation.mutate,
    isLoggingIn: loginMutation.isPending,
    loginError: extractErrorMessage(loginMutation.error),
    register: registerMutation.mutate,
    isRegistering: registerMutation.isPending,
    registerError: extractErrorMessage(registerMutation.error),
    logout: logoutMutation.mutate,
  };
}

function extractErrorMessage(error: unknown): string | null {
  if (!error) return null;
  return apiErrorMessage(error, "Unable to complete the request. Check your connection and try again.");
}
