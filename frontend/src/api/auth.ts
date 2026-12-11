import { apiClient } from "./client";
import type { AuthUser } from "../store/authStore";

export interface AuthResponse {
  accessToken: string;
  expiresInSeconds: number;
  user: AuthUser;
}

export async function registerRequest(payload: {
  email: string;
  password: string;
  fullName: string;
}): Promise<AuthResponse> {
  const { data } = await apiClient.post<AuthResponse>("/api/auth/register", payload);
  return data;
}

export async function loginRequest(payload: {
  email: string;
  password: string;
}): Promise<AuthResponse> {
  const { data } = await apiClient.post<AuthResponse>("/api/auth/login", payload);
  return data;
}

export async function logoutRequest(): Promise<void> {
  await apiClient.post("/api/auth/logout");
}

export async function forgotPasswordRequest(email: string): Promise<void> {
  await apiClient.post("/api/auth/forgot-password", { email });
}

export async function resetPasswordRequest(token: string, newPassword: string): Promise<void> {
  await apiClient.post("/api/auth/reset-password", { token, newPassword });
}

export async function verifyEmailRequest(token: string): Promise<void> {
  await apiClient.post("/api/auth/verify-email", null, { params: { token } });
}

export async function resendVerificationRequest(): Promise<void> {
  await apiClient.post("/api/auth/resend-verification");
}

export function googleLoginUrl(): string {
  const base = import.meta.env.VITE_API_BASE_URL ?? "http://localhost:8080";
  return `${base}/oauth2/authorization/google`;
}

export function githubLoginUrl(): string {
  const base = import.meta.env.VITE_API_BASE_URL ?? "http://localhost:8080";
  return `${base}/oauth2/authorization/github`;
}
