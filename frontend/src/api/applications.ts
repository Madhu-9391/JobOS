import { apiClient } from "./client";

export interface ApplicationItem {
  id: string;
  jobId: string;
  jobTitle: string;
  company: string;
  resumeId: string | null;
  stage: string;
  salaryOffered: number | null;
  notes: string | null;
  appliedAt: string | null;
  lastActivityAt: string;
  followupEmail?: string | null;
}

export interface ApplicationEvent {
  id: string;
  eventType: string;
  actor: string;
  payload: Record<string, unknown>;
  createdAt: string;
}

export const STAGES = [
  "PREPARED", "APPLIED", "OA", "ASSIGNMENT", "HR_ROUND", "TECHNICAL",
  "MANAGER_ROUND", "OFFER", "REJECTED", "GHOSTED",
] as const;

export async function fetchApplications(): Promise<ApplicationItem[]> {
  const { data } = await apiClient.get<ApplicationItem[]>("/api/applications");
  return data;
}

export async function createApplication(jobId: string, resumeId?: string): Promise<ApplicationItem> {
  const { data } = await apiClient.post<ApplicationItem>("/api/applications", { jobId, resumeId });
  return data;
}

export async function updateStage(
  applicationId: string, stage: string, note?: string, salaryOffered?: number
): Promise<ApplicationItem> {
  const { data } = await apiClient.patch<ApplicationItem>(
    `/api/applications/${applicationId}/stage`, { stage, note, salaryOffered });
  return data;
}

export async function fetchTimeline(applicationId: string): Promise<ApplicationEvent[]> {
  const { data } = await apiClient.get<ApplicationEvent[]>(`/api/applications/${applicationId}/timeline`);
  return data;
}

export async function fetchFollowUpDrafts(applicationId: string): Promise<ApplicationEvent[]> {
  const { data } = await apiClient.get<ApplicationEvent[]>(`/api/applications/${applicationId}/followup-drafts`);
  return data;
}

export async function sendFollowUp(
  applicationId: string,
  payload: { toEmail: string; subject: string; body: string }
): Promise<void> {
  await apiClient.post(`/api/applications/${applicationId}/followup/send`, payload);
}

export async function setFollowUpRecipient(applicationId: string, email: string): Promise<ApplicationItem> {
  const { data } = await apiClient.patch<ApplicationItem>(`/api/applications/${applicationId}/followup-recipient`, { email });
  return data;
}

export interface RecruiterReplyItem {
  id: string;
  userId: string;
  applicationId: string | null;
  referralEmailId: string | null;
  outboundEmailId: string | null;
  externalMessageId: string;
  fromEmail: string;
  subject: string | null;
  body: string | null;
  receivedAt: string;
  createdAt: string;
}
export async function fetchRecruiterReplies(): Promise<RecruiterReplyItem[]> {
  const { data } = await apiClient.get<RecruiterReplyItem[]>("/api/recruiter-replies");
  return data;
}

export async function fetchApplicationWorkflow(id:string):Promise<{state:string;outcome:string|null;updatedAt:string}|null>{
 const {data}=await apiClient.get<{state:string;outcome:string|null;updatedAt:string}|null>("/api/applications/"+id+"/workflow");return data;
}
