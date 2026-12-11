import { apiClient } from "./client";

export interface ApifyStatus {
  connected: boolean;
  tokenLast4: string | null;
  username: string | null;
}

export interface ApifyInputProperty {
  type?: string;
  title?: string;
  description?: string;
  enum?: Array<string | number | boolean>;
  default?: unknown;
  minimum?: number;
  maximum?: number;
  items?: { type?: string; enum?: Array<string | number | boolean> };
}

export interface ApifyStoreActor {
  actorId: string;
  title: string;
  description: string;
  readmeSummary: string;
  notice: string | null;
  verified: boolean;
  rating: number | null;
  reviewCount: number | null;
  totalUsers: number | null;
  pricingModel: string;
  storeUrl: string;
  pictureUrl: string | null;
}

export interface ApifyActorInspection {
  actorId: string;
  title: string;
  description: string | null;
  deprecated: boolean;
  buildNumber: string | null;
  inputSchema: {
    type?: string;
    title?: string;
    description?: string;
    required?: string[];
    properties?: Record<string, ApifyInputProperty>;
  } | null;
  exampleInput: Record<string, unknown>;
  schemaAvailable: boolean;
}

export interface DiscoverySource {
  id: string;
  label: string;
  portal: "LINKEDIN" | "NAUKRI" | "WELLFOUND" | "INSTAHYRE" | "OTHER";
  actorId: string;
  input: unknown;
  fieldMapping: unknown;
  maxItems: number;
  intervalMinutes: number;
  enabled: boolean;
  acknowledgedAt: string | null;
  previewedAt: string | null;
  lastRunAt: string | null;
  lastRunStatus: string | null;
  createdAt: string;
}

export interface DiscoveryRun {
  id: string;
  sourceId: string;
  status: "REQUESTED" | "RUNNING" | "FETCHING" | "SUCCEEDED" | "FAILED" | "TIMED_OUT" | "ABORTED";
  preview: boolean;
  itemsFetched: number;
  itemsValid: number;
  itemsSkipped: number;
  jobsCreated: number;
  jobsDuplicate: number;
  scoringStatus: "NOT_REQUESTED" | "PENDING" | "RUNNING" | "COMPLETED" | "SKIPPED_NO_MASTER_RESUME" | "FAILED";
  scoredJobs: number;
  scoringError: string | null;
  skipReasons: Record<string, number>;
  duplicateReasons: Record<string, number>;
  fieldMappingSuggestions: Record<string, { path: string; confidence: number }> | null;
  previewItems: Array<{
    index: number;
    raw: unknown;
    mapped?: Record<string, unknown>;
    skipReason: string | null;
    skipMessage: string | null;
  }> | null;
  costUsd: number | null;
  error: string | null;
  createdAt: string;
  startedAt: string | null;
  finishedAt: string | null;
}

export async function fetchApifyStatus(): Promise<ApifyStatus> {
  const { data } = await apiClient.get<ApifyStatus>("/api/discovery/apify");
  return data;
}

export async function connectApify(token: string): Promise<ApifyStatus> {
  const { data } = await apiClient.put<ApifyStatus>("/api/discovery/apify", { token });
  return data;
}

export async function searchApifyActors(query: string, limit = 12): Promise<ApifyStoreActor[]> {
  const { data } = await apiClient.get<ApifyStoreActor[]>("/api/discovery/actors/search", {
    params: { query, limit },
  });
  return data;
}

export async function fetchRelatedJobTitles(title: string): Promise<string[]> {
  const { data } = await apiClient.get<string[]>("/api/discovery/title-suggestions", { params: { title } });
  return data;
}

export async function inspectApifyActor(actorId: string): Promise<ApifyActorInspection> {
  const { data } = await apiClient.get<ApifyActorInspection>("/api/discovery/actors/inspect", {
    params: { actorId },
  });
  return data;
}

export async function prepareFallbackActor(): Promise<ApifyActorInspection> {
  const { data: build } = await apiClient.post<{ actorId: string; buildId: string; status: string }>("/api/discovery/actors/fallback");
  let status = build.status;
  for (let poll = 0; poll < 60 && ["READY", "RUNNING"].includes(status); poll++) {
    await new Promise(resolve => setTimeout(resolve, 3000));
    const response = await apiClient.get<{ status: string }>(`/api/discovery/actors/fallback/builds/${encodeURIComponent(build.buildId)}`);
    status = response.data.status;
  }
  if (status !== "SUCCEEDED") throw new Error(`Fallback actor build is ${status || "unknown"}. Check the build in Apify and retry.`);
  return inspectApifyActor(build.actorId);
}

export async function disconnectApify(): Promise<void> {
  await apiClient.delete("/api/discovery/apify");
}

export async function fetchDiscoverySources(): Promise<DiscoverySource[]> {
  const { data } = await apiClient.get<DiscoverySource[]>("/api/discovery/sources");
  return data;
}

export async function createDiscoverySource(payload: {
  label: string;
  portal: DiscoverySource["portal"];
  actorId: string;
  input: unknown;
  maxItems: number;
  intervalMinutes: number;
  acknowledged: boolean;
}): Promise<DiscoverySource> {
  const { data } = await apiClient.post<DiscoverySource>("/api/discovery/sources", payload);
  return data;
}

export async function deleteDiscoverySource(sourceId: string): Promise<void> {
  await apiClient.delete(`/api/discovery/sources/${sourceId}`);
}

export async function updateDiscoverySource(sourceId: string, payload: Partial<Pick<DiscoverySource, "enabled">> & { acknowledged?: boolean; fieldMapping?: unknown }): Promise<DiscoverySource> {
  const { data } = await apiClient.patch<DiscoverySource>(`/api/discovery/sources/${sourceId}`, payload);
  return data;
}

export async function previewDiscoverySource(sourceId: string): Promise<DiscoveryRun> {
  const { data } = await apiClient.post<DiscoveryRun>(`/api/discovery/sources/${sourceId}/preview`);
  return data;
}

export async function runDiscoverySource(sourceId: string, validateBeforeImport = false): Promise<DiscoveryRun> {
  const { data } = await apiClient.post<DiscoveryRun>(`/api/discovery/sources/${sourceId}/run`, null,
    { params: validateBeforeImport ? { validateBeforeImport: true } : undefined });
  return data;
}

export async function fetchDiscoveryRuns(sourceId: string): Promise<DiscoveryRun[]> {
  const { data } = await apiClient.get<DiscoveryRun[]>(`/api/discovery/sources/${sourceId}/runs`);
  return data;
}

export async function fetchTargetTitles(): Promise<string[]> {
  return (await apiClient.get<{ titles: string[] }>("/api/jobs/target-titles")).data.titles;
}

export async function saveTargetTitles(titles: string[]): Promise<string[]> {
  return (await apiClient.put<{ titles: string[] }>("/api/jobs/target-titles", { titles })).data.titles;
}
