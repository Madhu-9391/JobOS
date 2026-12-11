import { apiClient } from "./client";

export interface JobMatch {
  matchId: string;
  jobId: string;
  title: string;
  company: string;
  location: string | null;
  remoteType: string | null;
  salaryMin: number | null;
  salaryMax: number | null;
  applyUrl: string;
  atsScore: number;
  keywordScore: number;
  semanticScore: number;
  fitScore: number;
  resumeMatchPct: number;
  matchedSkills: string[];
  missingSkills: string[];
  priority: "GREEN" | "YELLOW" | "RED";
  status: "NEW" | "PROCESSING" | "BOOKMARKED" | "HIDDEN" | "PREPARED" | "MANUAL_REVIEW" | "APPLIED";
  scrapedAt: string;
}

export interface JobCatalogItem {
  jobId: string;
  matchId: string | null;
  title: string;
  company: string;
  location: string | null;
  remoteType: string | null;
  salaryMin: number | null;
  salaryMax: number | null;
  applyUrl: string;
  atsScore: number | null;
  keywordScore: number | null;
  semanticScore: number | null;
  fitScore: number | null;
  contextualScore: number | null;
  contextualRationale: string | null;
  resumeMatchPct: number | null;
  matchedSkills: string[];
  missingSkills: string[];
  priority: JobMatch["priority"] | null;
  status: JobMatch["status"];
  saved: boolean;
  scored: boolean;
  scrapedAt: string;
}

export interface JobCatalogPage {
  content: JobCatalogItem[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
  first: boolean;
  last: boolean;
}

export interface JobDetails {
  jobId: string;
  title: string;
  company: string;
  location: string | null;
  remoteType: string | null;
  description: string;
  applyUrl: string;
  source: string;
  scrapedAt: string;
}

export interface JobCatalogFilters {
  search?: string;
  priority?: string;
  savedOnly?: boolean;
  minAtsScore?: number;
  sort?: "newest" | "company" | "title";
  direction?: "asc" | "desc";
  page?: number;
  size?: number;
}

export async function fetchJobCatalog(filters: JobCatalogFilters): Promise<JobCatalogPage> {
  const { data } = await apiClient.get<JobCatalogPage>("/api/jobs", { params: filters });
  return data;
}

export async function fetchJobDetails(jobId: string): Promise<JobDetails> {
  const { data } = await apiClient.get<JobDetails>(`/api/jobs/${jobId}`);
  return data;
}

export async function setJobSaved(jobId: string, saved: boolean): Promise<void> {
  if (saved) {
    await apiClient.put(`/api/jobs/${jobId}/saved`);
  } else {
    await apiClient.delete(`/api/jobs/${jobId}/saved`);
  }
}

/** Pulls from every configured job board. Limited per user; the server answers 429 with a message when you hit it. */
export async function ingestJobs(): Promise<{ inserted: number }> {
  const { data } = await apiClient.post("/api/jobs/ingest");
  return data;
}

export async function rescoreJobs(): Promise<{ scored: number }> {
  const { data } = await apiClient.post("/api/jobs/rescore");
  return data;
}

export async function updateMatchStatus(matchId: string, status: string): Promise<void> {
  await apiClient.patch(`/api/jobs/${matchId}/status`, null, { params: { status } });
}

export async function addManualJob(payload: {
  title: string;
  company: string;
  description: string;
  applyUrl: string;
}): Promise<void> {
  await apiClient.post("/api/jobs/manual", payload);
}
