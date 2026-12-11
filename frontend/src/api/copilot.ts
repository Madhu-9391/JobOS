import { apiClient } from "./client";

export interface DetectedField {
  selector: string;
  label: string;
  fieldType: string;
  filledValue: string | null;
  required: boolean;
  needsHuman?: boolean;
  reason?: string;
}

export interface CopilotSession {
  id: string;
  platform: string;
  applicationUrl: string;
  status: "AWAITING_REVIEW" | "BLOCKED_CAPTCHA" | "BLOCKED_MFA" | "BLOCKED_USER_INPUT" | "BLOCKED_REQUIRED_FIELDS" | "SUBMITTED" | "SUBMISSION_UNVERIFIED" | "FAILED" | "EXPIRED" | "DISCARDED";
  detectedFields: DetectedField[];
  screenshotBase64: string;
  message?: string;
  createdAt: number;
  pagesVisited?: number;
  unresolvedRequiredFields?: string[];
  autoSubmitAttempted?: boolean;
}

export async function startCopilotSession(jobId: string, resumeId?: string): Promise<CopilotSession> {
  const { data } = await apiClient.post<CopilotSession>("/api/copilot/session", { jobId, resumeId });
  return data;
}

export async function startProfileResumeSync(resumeId: string, platform: "NAUKRI" | "WELLFOUND", profileUrl: string): Promise<CopilotSession> {
  const { data } = await apiClient.post<CopilotSession>("/api/copilot/profile-sync/session", { resumeId, platform, profileUrl });
  return data;
}

export async function uploadProfileResume(sessionId: string): Promise<CopilotSession> {
  const { data } = await apiClient.post<CopilotSession>(`/api/copilot/session/${sessionId}/profile-resume-upload`);
  return data;
}

export async function getCopilotSession(sessionId: string): Promise<CopilotSession> {
  const { data } = await apiClient.get<CopilotSession>(`/api/copilot/session/${sessionId}`);
  return data;
}

export async function continueCopilotSession(sessionId: string): Promise<CopilotSession> {
  const { data } = await apiClient.post<CopilotSession>(`/api/copilot/session/${sessionId}/continue`);
  return data;
}

export async function refillField(sessionId: string, selector: string, value: string): Promise<CopilotSession> {
  const { data } = await apiClient.post<CopilotSession>(`/api/copilot/session/${sessionId}/refill`, { selector, value });
  return data;
}

export type BrowserInteraction =
  | { action: "click"; x: number; y: number }
  | { action: "type"; text: string }
  | { action: "key"; key: "Enter" | "Tab" | "Escape" | "ArrowDown" | "ArrowUp" };

export async function interactWithCopilotSession(sessionId: string, action: BrowserInteraction): Promise<CopilotSession> {
  const { data } = await apiClient.post<CopilotSession>(`/api/copilot/session/${sessionId}/interaction`, action);
  return data;
}

export async function submitCopilotSession(sessionId: string): Promise<CopilotSession> {
  const { data } = await apiClient.post<CopilotSession>(`/api/copilot/session/${sessionId}/submit`);
  return data;
}

export async function discardCopilotSession(sessionId: string): Promise<void> {
  await apiClient.post(`/api/copilot/session/${sessionId}/discard`);
}

export async function confirmCopilotSubmission(sessionId: string): Promise<void> {
  await apiClient.post(`/api/copilot/session/${sessionId}/confirm-submission`);
}

export async function resolveCopilotNotSubmitted(sessionId:string):Promise<void>{
  await apiClient.post("/api/copilot/session/"+encodeURIComponent(sessionId)+"/resolve-not-submitted");
}
