import { apiClient } from "./client";

export interface BeastModeConfig {
  atsThreshold: number;
  maxApplicationsPerDay: number;
}

export interface BeastModeSettings {
  enabled: boolean;
  atsThreshold: number;
  maxApplicationsPerDay: number;
}

export interface BeastModeRun {
  id: string;
  status: "DISCOVERING" | "RUNNING" | "COMPLETED" | "PARTIALLY_COMPLETED" | "FAILED";
  jobsScanned: number;
  jobsQueuedForTailoring: number;
  applicationsCreated: number;
  applicationsSubmitted: number;
  referralsDrafted: number;
  startedAt: string;
  finishedAt: string | null;
  errors: Array<{ jobId?: string; error?: string; at?: string }>;
}

export async function fetchBeastModeSettings(): Promise<BeastModeSettings> {
  const { data } = await apiClient.get<BeastModeSettings>("/api/beast-mode/config");
  return data;
}

export async function enableBeastMode(config: BeastModeConfig): Promise<void> {
  await apiClient.post("/api/beast-mode/enable", config);
}

export async function disableBeastMode(): Promise<void> {
  await apiClient.post("/api/beast-mode/disable");
}

export async function triggerBeastModeRun(config: BeastModeConfig): Promise<BeastModeRun> {
  const { data } = await apiClient.post<BeastModeRun>("/api/beast-mode/run", config);
  return data;
}

export async function fetchBeastModeRuns(): Promise<BeastModeRun[]> {
  const { data } = await apiClient.get<BeastModeRun[]>("/api/beast-mode/runs");
  return data;
}

export interface WorkflowEvent {
  id: string;
  jobId: string;
  attempt: number;
  stage: string;
  recordedAt: string;
}
export async function fetchWorkflowEvents(runId: string): Promise<WorkflowEvent[]> {
  const { data } = await apiClient.get<WorkflowEvent[]>(`/api/beast-mode/runs/${runId}/events`);
  return data;
}
