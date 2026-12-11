import { apiClient } from "./client";
export interface AutomationPreferences {
  autoDiscoverContacts: boolean;
  autoSendReferrals: boolean;
  autoSendFollowups: boolean;
  autoSubmitApplications: boolean;
  allowedAutoSubmitDomains: string;
  companyDomainMappings: string;
  maxAutoSubmissionsPerDay: number;
  updatedAt?: string;
}
export async function fetchAutomationPreferences(): Promise<AutomationPreferences> {
  const { data } = await apiClient.get<AutomationPreferences>("/api/automation-preferences");
  return data;
}
export async function updateAutomationPreferences(payload: AutomationPreferences): Promise<AutomationPreferences> {
  const request = { ...payload };
  delete request.updatedAt;
  const { data } = await apiClient.put<AutomationPreferences>("/api/automation-preferences", request);
  return data;
}
