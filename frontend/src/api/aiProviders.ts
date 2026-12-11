import { apiClient } from "./client";

export type ProviderType = "OPENAI" | "ANTHROPIC" | "GEMINI" | "GROQ" | "DEEPSEEK" | "TOGETHER" | "OPENROUTER";

// Must stay in sync with ProviderType.java and the chk_user_ai_providers_type constraint (V15).
export const PROVIDER_TYPES: { type: ProviderType; label: string }[] = [
  { type: "OPENAI", label: "OpenAI" },
  { type: "ANTHROPIC", label: "Claude (Anthropic)" },
  { type: "GEMINI", label: "Gemini (Google)" },
  { type: "GROQ", label: "Groq" },
  { type: "DEEPSEEK", label: "DeepSeek" },
  { type: "TOGETHER", label: "Together AI" },
  { type: "OPENROUTER", label: "OpenRouter" },
];

export function providerLabel(type: ProviderType): string {
  return PROVIDER_TYPES.find((p) => p.type === type)?.label ?? type;
}

export type TestStatus = "OK" | "FAILED";

/** What the server returns about a provider. There is deliberately no key field - only its last 4 characters. */
export interface AiProvider {
  id: string;
  providerType: ProviderType;
  keyLast4: string;
  defaultModel: string | null;
  enabled: boolean;
  cloudConsentAt: string;
  lastTestStatus: TestStatus | null;
  lastTestedAt: string | null;
  createdAt: string;
}

export interface TestResult {
  status: TestStatus;
  message: string;
  model: string;
  testedAt: string;
}

// Must match AiTaskType.java, minus EMBEDDING, which always runs locally and cannot be routed.
export type AiTask =
  | "RESUME_TAILORING"
  | "RESUME_EXTRACTION"
  | "COVER_LETTER"
  | "INTERVIEW_PREP"
  | "CAREER_COACH"
  | "CAREER_ORCHESTRATION"
  | "ATS_CONTEXTUAL_SCORING"
  | "APPLICATION_FORM_ANSWER"
  | "ATS_KEYWORD_EXTRACTION"
  | "FOLLOWUP_DRAFT"
  | "REFERRAL_DRAFT";

export interface TaskRouting {
  task: AiTask;
  providerId: string | null;
  providerType: ProviderType | null;
  modelId: string | null;
  localOnly?: boolean;
}

export async function fetchProviders(): Promise<AiProvider[]> {
  const { data } = await apiClient.get<AiProvider[]>("/api/ai/providers");
  return data;
}

export async function createProvider(request: {
  providerType: ProviderType;
  apiKey: string;
  defaultModel?: string;
  cloudConsent: boolean;
}): Promise<AiProvider> {
  const { data } = await apiClient.post<AiProvider>("/api/ai/providers", request);
  return data;
}

/** Every field is optional; leaving one out leaves it unchanged. An empty defaultModel clears the override. */
export async function updateProvider(
  id: string,
  changes: { apiKey?: string; defaultModel?: string; enabled?: boolean },
): Promise<AiProvider> {
  const { data } = await apiClient.patch<AiProvider>(`/api/ai/providers/${id}`, changes);
  return data;
}

export async function deleteProvider(id: string): Promise<void> {
  await apiClient.delete(`/api/ai/providers/${id}`);
}

export async function testProvider(id: string): Promise<TestResult> {
  const { data } = await apiClient.post<TestResult>(`/api/ai/providers/${id}/test`);
  return data;
}

export async function fetchCloudSettings(): Promise<{ cloudEnabled: boolean }> {
  const { data } = await apiClient.get<{ cloudEnabled: boolean }>("/api/ai/settings");
  return data;
}

export async function setCloudEnabled(enabled: boolean): Promise<{ cloudEnabled: boolean }> {
  const { data } = await apiClient.put<{ cloudEnabled: boolean }>("/api/ai/settings/cloud", { enabled });
  return data;
}

export async function fetchRouting(): Promise<TaskRouting[]> {
  const { data } = await apiClient.get<TaskRouting[]>("/api/ai/routing");
  return data;
}

/** providerId null clears the pin, restoring the automatic best-available chain for that task. */
export async function setPin(task: AiTask, providerId: string | null, modelId: string | null = null): Promise<TaskRouting> {
  const { data } = await apiClient.put<TaskRouting>("/api/ai/routing", { task, providerId, modelId });
  return data;
}

export async function fetchModelOptions(): Promise<Partial<Record<ProviderType, string[]>>> {
  const { data } = await apiClient.get<Partial<Record<ProviderType, string[]>>>("/api/ai/models");
  return data;
}

export const LOCAL_AI_PROVIDER="00000000-0000-0000-0000-000000000000";
export interface AiTaskStatus {task:string;policy:string;provider:string|null;model:string|null;state:string;attempt:number;reason:string|null;updatedAt:string;}
export async function fetchAiExecutionStatus():Promise<AiTaskStatus[]>{
  const {data}=await apiClient.get<AiTaskStatus[]>("/api/ai/execution-status");return data;
}
export async function fetchLocalModels():Promise<{defaultModel:string;models:string[]}>{
  const {data}=await apiClient.get<{defaultModel:string;models:string[]}>("/api/ai/local-models");return data;
}
