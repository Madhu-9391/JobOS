import { apiClient } from "./client";

export interface InterviewPrediction {
  interviewProbabilityPct: number;
  responseProbabilityPct: number;
  expectedResponseDays: number | null;
  difficultyScore: number;
  confidencePct: number;
  confidenceNote: string;
  recommendations: string[];
}

export async function fetchPrediction(jobId: string): Promise<InterviewPrediction> {
  const { data } = await apiClient.get<InterviewPrediction>(`/api/predictions/${jobId}`);
  return data;
}
