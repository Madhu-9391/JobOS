import type { AxiosError } from "axios";

export interface ApiErrorBody {
  errorCode?: string;
  message?: string;
  correlationId?: string;
  fieldErrors?: Array<{ field: string; message: string }>;
}

/** Prefer a safe, actionable message returned by the API; use the caller's fallback only
 * for network failures, proxy errors, or responses that do not follow the API error contract. */
export function apiErrorMessage(error: unknown, fallback: string): string {
  if (!error || typeof error !== "object") return fallback;
  const body = (error as AxiosError<ApiErrorBody>).response?.data;
  if (!body) return fallback;
  if (body.fieldErrors?.length) {
    return body.fieldErrors.map((item) => `${item.field}: ${item.message}`).join(" · ");
  }
  const message = body.message?.trim() || fallback;
  return body.errorCode === "INTERNAL_ERROR" && body.correlationId
    ? `${message} (Reference: ${body.correlationId})`
    : message;
}
