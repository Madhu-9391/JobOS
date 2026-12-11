import { apiClient } from "./client";

export interface SystemStats {
  totalUsers: number;
  activeUsers: number;
  disabledUsers: number;
  beastModeEnabledUsers: number;
  totalJobsIngested: number;
  totalApplications: number;
  totalResumesTailored: number;
  totalReferralsSent: number;
  totalCoverLettersGenerated: number;
  totalBeastModeRuns: number;
}

export interface AdminUser {
  id: string;
  email: string;
  fullName: string;
  role: "USER" | "ADMIN";
  emailVerified: boolean;
  beastModeEnabled: boolean;
  oauthAccount: boolean;
  disabled: boolean;
  createdAt: string;
}

export interface AdminUserPage {
  content: AdminUser[];
  totalElements: number;
  totalPages: number;
  number: number;
}

export async function fetchSystemStats(): Promise<SystemStats> {
  const { data } = await apiClient.get<SystemStats>("/api/admin/stats");
  return data;
}

export async function fetchAdminUsers(page = 0, size = 25, includeDisabled = false): Promise<AdminUserPage> {
  const { data } = await apiClient.get<AdminUserPage>("/api/admin/users", {
    params: { page, size, includeDisabled },
  });
  return data;
}

export async function updateUserRole(userId: string, role: "USER" | "ADMIN"): Promise<AdminUser> {
  const { data } = await apiClient.patch<AdminUser>(`/api/admin/users/${userId}/role`, { role });
  return data;
}

export async function disableUser(userId: string): Promise<AdminUser> {
  const { data } = await apiClient.post<AdminUser>(`/api/admin/users/${userId}/disable`);
  return data;
}

export async function enableUser(userId: string): Promise<AdminUser> {
  const { data } = await apiClient.post<AdminUser>(`/api/admin/users/${userId}/enable`);
  return data;
}
