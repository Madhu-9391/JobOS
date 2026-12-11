import { timingSafeEqual } from "node:crypto";

export interface ModelMessage {
  role: "system" | "user";
  content: string;
}

export interface ModelChatRequest {
  model: string;
  stream: false;
  options?: { temperature?: number; num_predict?: number };
  messages: ModelMessage[];
}

export function tokenMatches(candidate: string, expected: string): boolean {
  const supplied = Buffer.from(candidate);
  const configured = Buffer.from(expected);
  return supplied.length === configured.length && timingSafeEqual(supplied, configured);
}

export function validateModelChatRequest(value: unknown, allowedModel: string): ModelChatRequest | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const body = value as Record<string, unknown>;
  if (typeof body.model !== "string" || body.model !== allowedModel ||
      !/^[a-zA-Z0-9._:/-]{1,120}$/.test(body.model) || body.model.includes("..") ||
      body.model.startsWith("/") || body.model.endsWith("/") || body.model.includes("//")) return null;
  if (body.stream !== false || !Array.isArray(body.messages) || body.messages.length < 1 || body.messages.length > 2) return null;
  const messages: ModelMessage[] = [];
  for (const item of body.messages) {
    if (!item || typeof item !== "object" || Array.isArray(item)) return null;
    const message = item as Record<string, unknown>;
    if ((message.role !== "system" && message.role !== "user") || typeof message.content !== "string" ||
        message.content.length < 1 || message.content.length > 10_000) return null;
    messages.push({ role: message.role, content: message.content });
  }
  if (messages.filter(message => message.role === "system").length !== 1 ||
      messages.filter(message => message.role === "user").length !== 1) return null;

  const rawOptions = body.options;
  let options: ModelChatRequest["options"];
  if (rawOptions !== undefined) {
    if (!rawOptions || typeof rawOptions !== "object" || Array.isArray(rawOptions)) return null;
    const candidate = rawOptions as Record<string, unknown>;
    if (candidate.temperature !== undefined && (typeof candidate.temperature !== "number" || candidate.temperature < 0 || candidate.temperature > 1)) return null;
    if (candidate.num_predict !== undefined && (!Number.isInteger(candidate.num_predict) || (candidate.num_predict as number) < 1 || (candidate.num_predict as number) > 256)) return null;
    options = {
      ...(candidate.temperature === undefined ? {} : { temperature: candidate.temperature as number }),
      ...(candidate.num_predict === undefined ? {} : { num_predict: candidate.num_predict as number }),
    };
  }
  return { model: body.model, stream: false, ...(options ? { options } : {}), messages };
}
