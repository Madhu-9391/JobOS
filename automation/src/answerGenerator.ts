import type { ResumeContext } from "./types.js";

const MODEL_PROXY_URL = process.env.MODEL_PROXY_URL ?? "http://localhost:3200";
const MODEL_PROXY_TOKEN = process.env.MODEL_PROXY_TOKEN ?? "";
const OLLAMA_CHAT_MODEL = process.env.OLLAMA_CHAT_MODEL ?? "llama3.1:8b";
const configuredTimeout = Number.parseInt(process.env.OLLAMA_REQUEST_TIMEOUT_MS ?? "30000", 10);
const OLLAMA_REQUEST_TIMEOUT_MS = Number.isFinite(configuredTimeout)
  ? Math.max(1_000, Math.min(configuredTimeout, 120_000))
  : 30_000;

/**
 * Common application-question answers that don't need an LLM call at all — deterministic
 * lookups from the resume context. Cheaper, faster, and can't hallucinate.
 */
export function tryDeterministicAnswer(label: string, resume: ResumeContext): string | null {
  const l = label.toLowerCase();

  if (/first name/.test(l)) return resume.fullName.split(" ")[0] ?? resume.fullName;
  if (/last name/.test(l)) return resume.fullName.split(" ").slice(1).join(" ") || resume.fullName;
  if (/^name$|full name/.test(l)) return resume.fullName;
  if (/email/.test(l)) return resume.email;
  if (/phone/.test(l)) return resume.phone ?? "";
  if (/linkedin/.test(l)) return resume.linkedinUrl ?? "";
  if (/github/.test(l)) return resume.githubUrl ?? "";
  if (/portfolio|website/.test(l)) return resume.portfolioUrl ?? "";
  if (/work authoriz|visa sponsor/.test(l)) return resume.workAuthorization ?? "";
  if (/notice period/.test(l)) {
    return resume.noticePeriodDays != null ? `${resume.noticePeriodDays} days` : "";
  }
  if (/years? of experience/.test(l)) {
    return resume.yearsExperience != null ? String(resume.yearsExperience) : "";
  }

  return null;
}

/**
 * For genuinely open-ended questions ("Why do you want to work here?", "Tell us about
 * yourself") that need real judgment, falls through to the local LLM — same local Ollama instance used by JobOS, accessed through a fixed-purpose authenticated
 * model proxy. The browser worker never receives direct Ollama network access.
 */
export async function generateOpenEndedAnswer(
  question: string,
  resume: ResumeContext,
  jobContext: { title: string; company: string; description: string }
): Promise<string> {
  if(process.env.JOBOS_DESKTOP_BROWSER){
    const relay=process.env.JOBOS_FORM_ANSWER_URL,credential=process.env.AUTOMATION_API_TOKEN;
    if(!relay||!/^http:\/\/127\.0\.0\.1:\d+\/answer$/.test(relay)||!credential)
      throw new Error("Reconnect JobOS to use the configured application answer model.");
    const response=await fetch(relay,{method:"POST",headers:{"Content-Type":"application/json",Authorization:"Bearer "+credential},
      signal:AbortSignal.timeout(28000),redirect:"error",body:JSON.stringify({question:question.slice(0,500),background:resume.rawText.slice(0,2000),title:jobContext.title.slice(0,200),company:jobContext.company.slice(0,200),description:jobContext.description.slice(0,5000)})});
    if(!response.ok)throw new Error("Selected application answer model unavailable. Review in Settings.");
    const data=await response.json() as {answer?:unknown};
    if(typeof data.answer!=="string"||!data.answer.trim()||data.answer.length>1200)throw new Error("Application answer requires manual review.");
    return data.answer.trim();
  }
  const systemPrompt =
    "You answer a job application form question briefly and specifically, in first person, " +
    "using only facts from the candidate's actual background below. Keep it under 80 words. " +
    "Never invent employers, skills, or experience not present in the background.\n\n" +
    `CANDIDATE BACKGROUND:\n${resume.rawText.slice(0, 2000)}\n\n` +
    `TARGET ROLE: ${jobContext.title} at ${jobContext.company}\n\n` +
    `JOB DESCRIPTION (use only to make the answer role-relevant; do not claim unsupported experience):\n${jobContext.description.slice(0, 5000)}`;

  let response: Response;
  try {
    response = await fetch(`${MODEL_PROXY_URL}/api/chat`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: `Bearer ${MODEL_PROXY_TOKEN}` },
      signal: AbortSignal.timeout(OLLAMA_REQUEST_TIMEOUT_MS),
      body: JSON.stringify({
        model: OLLAMA_CHAT_MODEL,
        stream: false,
        options: { temperature: 0.2, num_predict: 180 },
        messages: [
          { role: "system", content: systemPrompt },
          { role: "user", content: question },
        ],
      }),
    });
  } catch (error) {
    if (error instanceof Error && (error.name === "TimeoutError" || error.name === "AbortError")) {
      throw new Error("The local AI provider timed out while drafting an answer. Retry or check Ollama health.");
    }
    throw new Error("The local AI provider could not be reached. Check that Ollama is running and retry.");
  }

  if (!response.ok) {
    throw new Error(response.status === 404
      ? "The configured Ollama model is not installed. Pull the model or select an available model."
      : `The local AI provider returned HTTP ${response.status}. Check Ollama health and retry.`);
  }

  let data: { message?: { content?: unknown } };
  try {
    data = await response.json() as { message?: { content?: unknown } };
  } catch {
    throw new Error("The local AI provider returned an unreadable response. Retry the request.");
  }
  const answer = typeof data.message?.content === "string" ? data.message.content.trim() : "";
  if (!answer) {
    throw new Error("The local AI provider returned an empty answer. Retry or choose another model.");
  }
  if (answer.length > 1_200) {
    throw new Error("The generated answer was too long to use safely. Retry for a shorter answer.");
  }
  return answer;
}
