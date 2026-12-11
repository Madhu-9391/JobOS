import { apiClient } from "./client";

export interface CoverLetter {
  id: string;
  status: "PENDING" | "COMPLETE" | "FAILED";
  content: string | null;
  pdfDownloadUrl: string | null;
  error: string | null;
  createdAt: string;
  completedAt: string | null;
}

export async function generateCoverLetter(jobId: string, applicationId?: string): Promise<CoverLetter> {
  const { data } = await apiClient.post<CoverLetter>("/api/cover-letters/generate", { jobId, applicationId });
  return data;
}

export async function fetchCoverLetter(id: string): Promise<CoverLetter> {
  const { data } = await apiClient.get<CoverLetter>(`/api/cover-letters/${id}`);
  return data;
}
