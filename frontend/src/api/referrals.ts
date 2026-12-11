import { apiClient } from "./client";

export interface Contact {
  id: string;
  company: string;
  name: string;
  role: string | null;
  email: string | null;
  linkedinUrl: string | null;
  source: string;
  confidenceScore: number;
  createdAt: string;
  emailVerified: boolean;
  sourceUrl: string | null;
}

export interface ReferralEmailItem {
  id: string;
  contactId: string;
  contactName: string;
  applicationId: string | null;
  subject: string;
  body: string;
  status: string;
  sentAt: string | null;
  openedAt: string | null;
}

export async function fetchContacts(company?: string): Promise<Contact[]> {
  const { data } = await apiClient.get<Contact[]>("/api/contacts", {
    params: company ? { company } : undefined,
  });
  return data;
}

export async function addContact(payload: {
  company: string;
  name: string;
  role?: string;
  email?: string;
  linkedinUrl?: string;
}): Promise<Contact> {
  const { data } = await apiClient.post<Contact>("/api/contacts", payload);
  return data;
}

export async function updateContact(
  contactId: string,
  payload: { company: string; name: string; role?: string; email?: string; linkedinUrl?: string }
): Promise<Contact> {
  const { data } = await apiClient.put<Contact>(`/api/contacts/${contactId}`, payload);
  return data;
}

export async function archiveContact(contactId: string): Promise<void> {
  await apiClient.delete(`/api/contacts/${contactId}`);
}

export async function generateReferralDraft(payload: {
  contactId: string;
  jobId: string;
  applicationId?: string;
}): Promise<ReferralEmailItem> {
  const { data } = await apiClient.post<ReferralEmailItem>("/api/referrals/draft", payload);
  return data;
}

export async function sendReferral(
  referralId: string,
  payload: { subject: string; body: string }
): Promise<ReferralEmailItem> {
  const { data } = await apiClient.post<ReferralEmailItem>(`/api/referrals/${referralId}/send`, payload);
  return data;
}

export async function fetchReferralsForApplication(applicationId: string): Promise<ReferralEmailItem[]> {
  const { data } = await apiClient.get<ReferralEmailItem[]>(`/api/referrals/by-application/${applicationId}`);
  return data;
}

export async function discoverContacts(payload: { company: string; domain: string }): Promise<Contact[]> {
  const { data } = await apiClient.post<Contact[]>("/api/contacts/discover", payload);
  return data;
}
