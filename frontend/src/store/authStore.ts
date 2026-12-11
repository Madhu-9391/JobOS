import { create } from "zustand";

export interface AuthUser {
  id: string;
  email: string;
  fullName: string;
  role: "USER" | "ADMIN";
  emailVerified: boolean;
}

interface AuthState {
  accessToken: string | null;
  user: AuthUser | null;
  isInitializing: boolean; // true until the initial silent-refresh attempt completes
  setSession: (accessToken: string, user: AuthUser) => void;
  clearSession: () => void;
  setInitializing: (value: boolean) => void;
}

/**
 * Deliberately NOT persisted to localStorage/sessionStorage — an access token sitting in
 * localStorage is readable by any injected script (XSS blast radius). It lives only in
 * memory here and is re-obtained via the httpOnly refresh_token cookie on page load
 * (see api/client.ts's silent-refresh-on-boot logic).
 */
export const useAuthStore = create<AuthState>((set) => ({
  accessToken: null,
  user: null,
  isInitializing: true,
  setSession: (accessToken, user) => set({ accessToken, user }),
  clearSession: () => set({ accessToken: null, user: null }),
  setInitializing: (value) => set({ isInitializing: value }),
}));
