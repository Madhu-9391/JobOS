import { apiClient } from "./client";

export interface InterviewQuestion {
  question: string;
  category: "BEHAVIORAL" | "TECHNICAL";
  tip: string;
}

export interface InterviewPrep {
  id: string;
  status: "PENDING" | "COMPLETE" | "FAILED";
  questions: InterviewQuestion[];
  error: string | null;
  createdAt: string;
  completedAt: string | null;
}

export async function generateInterviewPrep(jobId: string): Promise<InterviewPrep> {
  const { data } = await apiClient.post<InterviewPrep>("/api/interview-prep/generate", { jobId });
  return data;
}

export async function fetchInterviewPrep(id: string): Promise<InterviewPrep> {
  const { data } = await apiClient.get<InterviewPrep>(`/api/interview-prep/${id}`);
  return data;
}
