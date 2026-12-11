import { apiClient } from "./client";

export type CareerTask = {
  id: string; agentType: string; title: string; rationale: string; recommendedAction: string;
  priority: "CRITICAL" | "HIGH" | "MEDIUM" | "LOW"; status: string; attempts: number; maxAttempts: number; result?: string | null;
};
export type CareerRun = { run: { id: string; status: string; goal: string; summary: string; createdAt: string }; tasks: CareerTask[] };
export type CareerOverview = {
  metrics: { jobMatches: number; applications: number; activeTasks: number; memories: number; plansCreated: number };
  outcomes: { agentType: string; outcome: string; total: number }[];
  recentRuns: { id: string; status: string; goal: string; summary: string; createdAt: string }[];
  agents: { id: string; name: string; purpose: string }[];
};
export type CareerMemory = { id: string; key: string; category: string; content: string; source: string; confidence: number; updatedAt: string };

export async function fetchCareerOverview() {
  return (await apiClient.get<CareerOverview>("/api/career-os/overview")).data;
}
export async function createCareerPlan(goal?: string) {
  return (await apiClient.post<CareerRun>("/api/career-os/plans", { goal })).data;
}
export async function fetchCareerPlan(id: string) {
  return (await apiClient.get<CareerRun>(`/api/career-os/plans/${id}`)).data;
}
export async function fetchCareerMemories() {
  return (await apiClient.get<CareerMemory[]>("/api/career-os/memory")).data;
}
export async function saveCareerMemory(payload: { key: string; category: string; content: string }) {
  return (await apiClient.post<CareerMemory[]>("/api/career-os/memory", payload)).data;
}
export async function deleteCareerMemory(id: string) { await apiClient.delete(`/api/career-os/memory/${id}`); }
export async function executeCareerTask(id: string) {
  return (await apiClient.post(`/api/career-os/tasks/${id}/execute`)).data;
}
export async function updateCareerTask(id: string, action: "START" | "COMPLETE" | "BLOCK" | "CANCEL") {
  return (await apiClient.post(`/api/career-os/tasks/${id}/action`, { action })).data;
}
export async function recordCareerOutcome(id: string, outcome: string, notes?: string) {
  await apiClient.post(`/api/career-os/tasks/${id}/outcomes`, { outcome, notes });
}
