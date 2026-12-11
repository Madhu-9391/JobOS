import { apiClient } from "./client";

export interface DashboardData {
  totalApplications: number;
  applicationsByStage: Record<string, number>;
  responseRatePct: number;
  offers: number;
  resumeVersionsCreated: number;
  emailsSent: number;
  referralsRequested: number;
  referralsOpened: number;
  atsTrend: { date: string; avgAtsScore: number; jobCount: number }[];
  companyInsights: { company: string; applications: number; latestStage: string }[];
  lastSevenDays: { applicationsSubmitted: number; referralsRequested: number; interviewsScheduled: number };
}

export async function fetchDashboard(): Promise<DashboardData> {
  const { data } = await apiClient.get<DashboardData>("/api/analytics/dashboard");
  return data;
}
