import { apiClient } from "./client";

export interface ResumeResponse {
  id: string;
  type: string;
  version: number;
  extractedJson: {
    skills?: string[];
    yearsExperience?: number | null;
    educationLevel?: string | null;
    extractionMode?: "RULE_BASED_PARTIAL";
    achievements?: string[];
  };
  createdAt: string;
  atsScore: number | null;
  isActive: boolean;
}

export type ResumeUploadStage =
  | "EXTRACTING_TEXT"
  | "ANALYZING"
  | "LOCAL_AI"
  | "LOCAL_FALLBACK"
  | "PARTIAL_EXTRACTION"
  | "GENERATING_EMBEDDING"
  | "COMPLETE"
  | "FAILED";

export interface ResumeUploadProgress {
  stage: ResumeUploadStage;
}

export async function uploadMasterResume(rawText: string, uploadId: string): Promise<ResumeResponse> {
  const { data } = await apiClient.post<ResumeResponse>("/api/resumes/master", { rawText }, {
    headers: { "X-Resume-Upload-Id": uploadId },
  });
  return data;
}

export async function uploadMasterResumeFile(file: File, uploadId: string): Promise<ResumeResponse> {
  const formData = new FormData();
  formData.append("file", file);
  const { data } = await apiClient.post<ResumeResponse>("/api/resumes/master/upload", formData, {
    headers: { "Content-Type": "multipart/form-data", "X-Resume-Upload-Id": uploadId },
  });
  return data;
}

export async function fetchResumeUploadProgress(uploadId: string): Promise<ResumeUploadProgress> {
  const { data } = await apiClient.get<ResumeUploadProgress>(
    `/api/resumes/master/upload-progress/${encodeURIComponent(uploadId)}`,
  );
  return data;
}

export async function fetchActiveMasterResume(): Promise<ResumeResponse | null> {
  const { data, status } = await apiClient.get<ResumeResponse>("/api/resumes/master", {
    validateStatus: (s: number) => s === 200 || s === 204,
  });
  return status === 204 ? null : data;
}


export interface LatexTemplateResponse {
  id: string;
  originalFilename: string;
  createdAt: string;
  updatedAt: string;
}

export async function fetchLatexTemplate(): Promise<LatexTemplateResponse | null> {
  const { data, status } = await apiClient.get<LatexTemplateResponse | null>(
    "/api/resumes/latex-template",
    { validateStatus: (s: number) => s === 200 || s === 204 },
  );
  return status === 204 ? null : data;
}

export async function uploadLatexTemplate(file: File): Promise<LatexTemplateResponse> {
  const formData = new FormData();
  formData.append("file", file);
  const { data } = await apiClient.post<LatexTemplateResponse>(
    "/api/resumes/latex-template",
    formData,
    { headers: { "Content-Type": "multipart/form-data" } },
  );
  return data;
}

export async function deleteLatexTemplate(): Promise<void> {
  await apiClient.delete("/api/resumes/latex-template");
}
