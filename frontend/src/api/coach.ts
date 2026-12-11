import { apiClient } from "./client";

export interface ChatMessage {
  id: string;
  role: "USER" | "ASSISTANT";
  content: string;
  createdAt: string;
}

export interface SkillGap {
  skill: string;
  missingFromCount: number;
  missingFromPct: number;
}

export interface SkillGapResponse {
  topMissingSkills: SkillGap[];
  jobsAnalyzed: number;
}

export async function sendChatMessage(message: string): Promise<ChatMessage> {
  const { data } = await apiClient.post<ChatMessage>("/api/coach/chat", { message });
  return data;
}

export async function fetchChatHistory(): Promise<ChatMessage[]> {
  const { data } = await apiClient.get<ChatMessage[]>("/api/coach/history");
  return data;
}

export async function fetchSkillGaps(): Promise<SkillGapResponse> {
  const { data } = await apiClient.get<SkillGapResponse>("/api/coach/skill-gaps");
  return data;
}
