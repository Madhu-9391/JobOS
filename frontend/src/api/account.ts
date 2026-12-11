import { apiClient } from "./client";

export interface DataExport {
  profile: { email: string; fullName: string; createdAt: string };
  masterResume: { rawText: string; extractedJson: unknown } | null;
  applications: { jobTitle: string; company: string; stage: string; appliedAt: string; notes: string | null }[];
  contacts: { company: string; name: string; role: string | null; email: string | null }[];
  exportedAt: string;
}

export async function deleteAccount(password?: string): Promise<void> {
  await apiClient.post("/api/account/delete", password ? { password } : {});
}

export async function exportAccountData(): Promise<DataExport> {
  const { data } = await apiClient.get<DataExport>("/api/account/export");
  return data;
}

export interface Profile {
  phone: string | null;
  linkedinUrl: string | null;
  githubUrl: string | null;
  portfolioUrl: string | null;
  workAuthorization: string | null;
  noticePeriodDays: number | null;
}

export async function fetchProfile(): Promise<Profile> {
  const { data } = await apiClient.get<Profile>("/api/account/profile");
  return data;
}

export async function updateProfile(profile: Profile): Promise<Profile> {
  const { data } = await apiClient.patch<Profile>("/api/account/profile", profile);
  return data;
}
