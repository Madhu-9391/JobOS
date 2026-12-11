import { apiClient } from "./client";
import type { JobDetails } from "./jobs";

export function isLinkedInApplication(url: string): boolean {
  try {
    const host = new URL(url.trim()).hostname.toLowerCase().replace(/\.$/, "");
    return host === "linkedin.com" || host.endsWith(".linkedin.com") || host === "lnkd.in" || host.endsWith(".lnkd.in");
  } catch {
    return false;
  }
}

export async function importLinkedInJob(input: {
  title: string;
  company: string;
  description: string;
  applyUrl: string;
}): Promise<JobDetails> {
  return (await apiClient.post<JobDetails>("/api/jobs/linkedin", input)).data;
}
