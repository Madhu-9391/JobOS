import { apiClient } from "./client";

export interface TailoredResumeResult {
  id: string;
  version: number;
  parentResumeId: string | null;
  atsBefore: number;
  atsAfter: number;
  addedKeywords: string[];
  removedKeywords: string[];
  pdfDownloadUrl: string | null;
  docxDownloadUrl: string | null;
  latexSource: string;
}

export interface DiffLine {
  type: "EQUAL" | "INSERT" | "DELETE";
  text: string;
}

export interface ResumeDiff {
  addedKeywords: string[];
  removedKeywords: string[];
  atsBefore: number;
  atsAfter: number;
  lines: DiffLine[];
  matchedSkills?: string[] | null;
  missingSkills?: string[] | null;
}

export async function tailorResume(jobId: string): Promise<TailoredResumeResult> {
  const { data } = await apiClient.post<TailoredResumeResult>("/api/resumes/tailor", { jobId });
  return data;
}

export interface ResumeDownloadLink {
  format: "pdf" | "docx";
  downloadUrl: string;
}

export async function fetchResumeDownloadLink(resumeId: string, format: "pdf" | "docx"): Promise<ResumeDownloadLink> {
  const { data } = await apiClient.get<ResumeDownloadLink>(`/api/resumes/${resumeId}/download`, { params: { format } });
  return data;
}

export async function fetchResumeDiff(resumeId: string): Promise<ResumeDiff> {
  const { data } = await apiClient.get<ResumeDiff>(`/api/resumes/${resumeId}/diff`);
  return data;
}

export interface ResumeVersion {
  id: string;
  type: string;
  version: number;
  atsScore: number | null;
  isActive: boolean;
  createdAt: string;
  extractedJson: {
    skills?: string[];
    yearsExperience?: number;
    educationLevel?: string;
    achievements?: string[];
  };
}

export async function fetchVersionHistory(jobId: string): Promise<ResumeVersion[]> {
  const { data } = await apiClient.get<ResumeVersion[]>(`/api/resumes/tailored/${jobId}/versions`);
  return data;
}

export async function rollbackToVersion(resumeId: string): Promise<void> {
  await apiClient.post(`/api/resumes/${resumeId}/rollback`);
}
