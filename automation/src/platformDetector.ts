import type { AtsPlatform } from "./types.js";

/**
 * URL-based detection first (cheap, reliable for the common hosting patterns), falling back
 * to "unknown" — which still works via the generic label-based filler in formDetector.ts,
 * just without each platform's specific refinements (e.g. Greenhouse's iframe embed handling).
 */
export function detectPlatform(url: string): AtsPlatform {
  const host = safeHostname(url);

  if (host.includes("greenhouse.io") || host.includes("job-boards.greenhouse.io")) return "greenhouse";
  if (host.includes("lever.co")) return "lever";
  if (host.includes("myworkdayjobs.com") || host.includes("workday.com")) return "workday";
  if (host.includes("ashbyhq.com")) return "ashby";
  if (host.includes("smartrecruiters.com")) return "smartrecruiters";

  return "unknown";
}

function safeHostname(url: string): string {
  try {
    return new URL(url).hostname.toLowerCase();
  } catch {
    return "";
  }
}
