import { BrowserCapacityError, SessionGate } from "./admission.js";
import { attachProfileResume, onProfilePlatform } from './profileResumeUpload.js';
import express, { type Request, type Response, type RequestHandler } from "express";
import { submissionAttempted, submitAndCheckReceipt } from "./submissionReceipt.js";
import type { Locator } from "playwright";
import { timingSafeEqual } from "node:crypto";
import { assertSafeApplicationUrl } from "./networkSafety.js";
import { z } from "zod";
import { browserSessionManager, CurrentBrowserRequiredError } from "./browserSessionManager.js";
import { detectPlatform } from "./platformDetector.js";
import { detectAndFillForm } from "./formDetector.js";
import { PLATFORM_CONFIGS } from "./platforms/platformConfigs.js";

const app = express();
app.disable("x-powered-by");
app.use(express.json({ limit: "14mb" }));

/** Keep internal browser/network exceptions in server diagnostics, not API responses. */
function logAutomationFailure(operation: string, error: unknown): void {
  const errorType = error instanceof Error ? error.name : "UnknownError";
  console.error(`[automation] ${operation} failed (${errorType})`);
}

const serviceToken = process.env.AUTOMATION_API_TOKEN;
if (!serviceToken || serviceToken.length < 32 ||
    ((process.env.JOBOS_PRODUCTION_MODE === "true" || process.env.JOBOS_DESKTOP_BROWSER) &&
      serviceToken === "jobos-local-automation-token-change-before-production")) {
  throw new Error("AUTOMATION_API_TOKEN must be a unique secret of at least 32 characters; local sample credentials are rejected");
}

function safeTokenEqual(candidate: string): boolean {
  const a = Buffer.from(candidate);
  const b = Buffer.from(serviceToken!);
  return a.length === b.length && timingSafeEqual(a, b);
}

app.use((req, res, next) => {
  if (req.path === "/health") return next();
  const header = req.header("authorization") ?? "";
  if (!header.startsWith("Bearer ") || !safeTokenEqual(header.slice(7))) {
    return res.status(401).json({ error: "Unauthorized automation service request" });
  }
  next();
});

// Mutating requests must not race one another, including explicit submit and discard.
const sessionGate = new SessionGate();
function exclusiveSessionAction(handler: (req: Request, res: Response) => Promise<unknown>): RequestHandler {
  return (req, res, next) => {
    const release = sessionGate.acquire(req.params.id);
    if (!release) { res.status(409).json({ code: "SESSION_BUSY", error: "Another browser action is in progress. Refresh before retrying." }); return; }
    // Release when the actual operation settles, not when its client disconnects.
    Promise.resolve().then(() => handler(req, res)).catch(next).finally(release);
  };
}

const resumeContextSchema = z.object({
  fullName: z.string(),
  email: z.string().email(),
  phone: z.string().optional(),
  linkedinUrl: z.string().optional(),
  githubUrl: z.string().optional(),
  portfolioUrl: z.string().optional(),
  rawText: z.string(),
  skills: z.array(z.string()),
  yearsExperience: z.number().optional(),
  noticePeriodDays: z.number().optional(),
  workAuthorization: z.string().optional(),
});

const jobContextSchema = z.object({
  title: z.string(),
  company: z.string(),
  description: z.string(),
});

const sessionContexts = new Map<string, {
  resume: z.infer<typeof resumeContextSchema>;
  job: z.infer<typeof jobContextSchema>;
  attachment?: { fileName: string; mimeType: "application/pdf"; base64: string };
  coverLetterAttachment?: { fileName: string; mimeType: "application/pdf"; base64: string };
  platform: ReturnType<typeof detectPlatform>;
  autoSubmit: boolean;
}>();
const profileAttachments = new Map<string, { platform: "naukri" | "wellfound"; attachment: { fileName: string; mimeType: "application/pdf"; base64: string } }>();

// BrowserSessionManager expires abandoned sessions; keep the parallel prompt/context map bounded too.
const contextReaper = setInterval(() => {
  for (const id of new Set([...sessionContexts.keys(), ...profileAttachments.keys()])) {
    if (!browserSessionManager.get(id)) { sessionContexts.delete(id); profileAttachments.delete(id); }
  }
}, 60_000);
contextReaper.unref();

const createSessionSchema = z.object({
  ownerId: z.string().uuid().optional(),
  applicationUrl: z.string().url(),
  resume: resumeContextSchema,
  job: jobContextSchema,
  resumeAttachment: z.object({
    fileName: z.string().min(1).max(180),
    mimeType: z.literal("application/pdf"),
    base64: z.string().min(1).max(11_200_000),
  }).optional(),
  coverLetterAttachment: z.object({ fileName: z.string().min(1).max(180), mimeType: z.literal("application/pdf"), base64: z.string().min(1).max(1_398_104) }).optional(),
  autoSubmit: z.boolean().default(false),
});

const profileSyncSchema = z.object({
  ownerId: z.string().uuid().optional(),
  profileUrl: z.string().url(),
  platform: z.enum(["naukri", "wellfound"]),
  resumeAttachment: z.object({ fileName: z.string().min(1).max(180), mimeType: z.literal("application/pdf"), base64: z.string().min(1).max(11_200_000) }),
});

app.post("/automate/profile-sync/session", async (req, res) => {
  const parsed = profileSyncSchema.safeParse(req.body);
  if (!parsed.success) return res.status(400).json({ error: "Invalid profile sync request" });
  const { profileUrl, platform, resumeAttachment } = parsed.data;
  if (!onProfilePlatform(profileUrl, platform)) {
    return res.status(400).json({ error: "Profile URL does not belong to the requested supported platform" });
  }
  let sessionId: string | undefined;
  try {
    await assertSafeApplicationUrl(profileUrl);
    const { id, page } = await browserSessionManager.createSession(profileUrl, assertSafeApplicationUrl, parsed.data.ownerId);
    sessionId = id;
    profileAttachments.set(id, { platform, attachment: resumeAttachment });
    let status: "AWAITING_REVIEW" | "BLOCKED_USER_INPUT" = "BLOCKED_USER_INPUT";
    let message = "Open the profile resume section, check the current file, and attach the tailored PDF if needed.";
    try {
      const confirmed = await attachProfileResume(page, platform, resumeAttachment);
      status = "AWAITING_REVIEW";
      message = profileUploadMessage(confirmed);
    } catch (error) {
      logAutomationFailure("profile-sync-initial-attachment", error);
    }
    const meta = browserSessionManager.updateMeta(id, {
      platform: "unknown", status, message, screenshotBase64: (await page.screenshot({ fullPage: false, timeout: 8000 })).toString("base64"),
    });
    res.json(meta);
  } catch (error) {
    if (sessionId) { await browserSessionManager.closeSession(sessionId, "FAILED"); profileAttachments.delete(sessionId); }
    if (error instanceof CurrentBrowserRequiredError) return res.status(428).json({ code: "CURRENT_BROWSER_REQUIRED", error: "Authorize your current local browser and reconnect the desktop agent." });
    if (error instanceof BrowserCapacityError) return res.status(503).json({ code: "BROWSER_CAPACITY", error: "Browser worker at capacity. Try again later." });
    logAutomationFailure("profile-sync-session", error);
    res.status(500).json({ error: "Could not open the profile session." });
  }
});

function profileUploadMessage(confirmed: boolean): string {
  return confirmed ? "The platform confirmed the resume upload." : "PDF attached. Check the profile for a save control or upload confirmation.";
}

app.post("/automate/session/:id/profile-resume-upload", exclusiveSessionAction(async (req, res) => {
  const session = browserSessionManager.get(req.params.id);
  const profile = profileAttachments.get(req.params.id);
  if (!session || !profile) return res.status(404).json({ error: "Profile session not found or expired" });
  try {
    const confirmed = await attachProfileResume(session.page, profile.platform, profile.attachment);
    const meta = await browserSessionManager.captureScreenshot(req.params.id);
    if (!meta) return res.status(404).json({ error: 'Profile session expired while uploading the resume' });
    res.json(browserSessionManager.updateMeta(req.params.id, {
      status: 'AWAITING_REVIEW',
      message: profileUploadMessage(confirmed),
    }));
  } catch (error) {
    logAutomationFailure("profile-resume-upload", error);
    res.status(409).json({ error: "Could not attach the tailored resume. Review the visible profile page." });
  }
}));

/**
 * Starts a browser session, attaches the selected tailored PDF, and processes a bounded number
 * of ordinary multi-page form steps. Auto-submit is only enabled by the authenticated core API
 * after the user has opted in and allow-listed this employer domain. CAPTCHA/MFA, required legal
 * declarations, unresolved required fields, and unsupported controls stop the workflow.
 */
app.post("/automate/session", async (req, res) => {
  const parseResult = createSessionSchema.safeParse(req.body);
  if (!parseResult.success) {
    return res.status(400).json({ error: "Invalid request", details: parseResult.error.flatten() });
  }
  const { applicationUrl, resume, job, resumeAttachment, coverLetterAttachment, autoSubmit } = parseResult.data;

  let sessionId: string | null = null;
  try {
    await assertSafeApplicationUrl(applicationUrl);
    const { id, page } = await browserSessionManager.createSession(applicationUrl, assertSafeApplicationUrl, parseResult.data.ownerId);
    sessionId = id;

    const platform = detectPlatform(applicationUrl);
    sessionContexts.set(id, { resume, job, attachment: resumeAttachment, coverLetterAttachment, platform, autoSubmit });
    const result = await detectAndFillForm(page, platform, resume, job, resumeAttachment, autoSubmit, applicationUrl, coverLetterAttachment);

    const screenshotBuffer = await page.screenshot({ fullPage: false, timeout: 8000 });
    const screenshotBase64 = screenshotBuffer.toString("base64");

    const status = result.submitConfirmed ? "SUBMITTED"
      : result.submitAttempted ? "SUBMISSION_UNVERIFIED"
      : result.blockedReason === "CAPTCHA" ? "BLOCKED_CAPTCHA"
      : result.blockedReason === "MFA" ? "BLOCKED_MFA"
      : result.blockedReason === "USER_INPUT" ? "BLOCKED_USER_INPUT"
      : autoSubmit && result.unresolvedRequiredFields.length > 0 ? "BLOCKED_REQUIRED_FIELDS"
      : "AWAITING_REVIEW";

    const message = result.message || PLATFORM_CONFIGS[platform].notes;
    const meta = browserSessionManager.updateMeta(id, {
      platform,
      status,
      detectedFields: result.detectedFields,
      screenshotBase64,
      message,
      pagesVisited: result.pagesVisited,
      unresolvedRequiredFields: result.unresolvedRequiredFields,
      autoSubmitAttempted: result.submitAttempted,
    });

    if (status === "SUBMITTED") {
      await browserSessionManager.closeSession(id, "SUBMITTED");
      sessionContexts.delete(id);
    }
    res.json(meta);
  } catch (error) {
    if (sessionId) {
      await browserSessionManager.closeSession(sessionId, "FAILED");
      sessionContexts.delete(sessionId);
    }
    if (error instanceof CurrentBrowserRequiredError) return res.status(428).json({ code: "CURRENT_BROWSER_REQUIRED", error: "Authorize your current local browser and reconnect the desktop agent." });
    if (error instanceof BrowserCapacityError) return res.status(503).json({ code: "BROWSER_CAPACITY", error: "Browser worker at capacity. Try again later." });
    logAutomationFailure("create-session", error);
    res.status(500).json({ code: "AUTOMATION_SESSION_FAILED", error: "Could not start the application assistant. Check the application URL and try again." });
  }
});

const refillSchema = z.object({ selector: z.string().min(1).max(500), value: z.string().max(10000) });

/** Lets the user correct/override a specific field's value before submitting. */
app.post("/automate/session/:id/refill", exclusiveSessionAction(async (req, res) => {
  const parseResult = refillSchema.safeParse(req.body);
  if (!parseResult.success) {
    return res.status(400).json({ error: "Invalid request" });
  }

  const session = browserSessionManager.get(req.params.id);
  if (!session) return res.status(404).json({ error: "Session not found or expired" });

  try {
    const contexts = [session.page, ...session.page.frames().filter(frame => frame !== session.page.mainFrame())];
    let locator: Locator | null = null;
    for (const context of contexts) {
      const candidate = context.locator(parseResult.data.selector).first();
      if (await candidate.count().catch(() => 0)) {
        locator = candidate;
        if (await candidate.isVisible().catch(() => false)) break;
      }
    }
    if (!locator) return res.status(404).json({ error: "The form field is no longer available on the current page" });
    const type = await locator.getAttribute("type");
    const tag = await locator.evaluate(el => el.tagName.toLowerCase());
    if (type === "checkbox" || type === "radio") {
      if (parseResult.data.value.toLowerCase() === "true" || parseResult.data.value === "1") await locator.check();
      else await locator.uncheck();
    } else if (tag === "select") {
      await locator.selectOption(parseResult.data.value);
    } else {
      await locator.fill(parseResult.data.value);
    }
    const screenshotBuffer = await session.page.screenshot({ fullPage: false, timeout: 8000 });
    const refreshedFields = session.meta.detectedFields.map(field => field.selector === parseResult.data.selector
      ? { ...field, filledValue: parseResult.data.value, needsHuman: false, reason: undefined } : field);
    const meta = browserSessionManager.updateMeta(req.params.id, {
      status: session.meta.status === "BLOCKED_REQUIRED_FIELDS" || session.meta.status === "BLOCKED_USER_INPUT" ? "AWAITING_REVIEW" : session.meta.status,
      detectedFields: refreshedFields,
      screenshotBase64: screenshotBuffer.toString("base64"),
      unresolvedRequiredFields: (session.meta.unresolvedRequiredFields ?? []).filter(label => !label.startsWith(refreshedFields.find(f => f.selector === parseResult.data.selector)?.label ?? "__none__")),
    });
    res.json(meta);
  } catch (error) {
    logAutomationFailure("refill-field", error);
    res.status(500).json({ code: "AUTOMATION_FIELD_UPDATE_FAILED", error: "Could not update that application field. Refresh the session and try again." });
  }
}));

app.get("/automate/session/:id", (req, res) => {
  const session = browserSessionManager.get(req.params.id);
  if (!session) return res.status(404).json({ error: "Session not found or expired" });
  res.json(session.meta);
});

// This is a deliberately small remote-control surface for the user-authentication handoff.
// It is authenticated service-to-service, does not persist keystrokes, and never exposes a
// generic JavaScript-evaluation or navigation primitive. A user may type a password/MFA code
// into the visible JobOS session, but the value exists only for the duration of Playwright's
// keyboard event and in the target site's live browser context.
const interactionSchema = z.discriminatedUnion("action", [
  z.object({ action: z.literal("click"), x: z.number().finite().min(0).max(10_000), y: z.number().finite().min(0).max(10_000) }),
  z.object({ action: z.literal("type"), text: z.string().min(1).max(2_000) }),
  z.object({ action: z.literal("key"), key: z.enum(["Enter", "Tab", "Escape", "ArrowDown", "ArrowUp"]) }),
]);

app.post("/automate/session/:id/interaction", exclusiveSessionAction(async (req, res) => {
  const parsed = interactionSchema.safeParse(req.body);
  if (!parsed.success) return res.status(400).json({ error: "Invalid interactive browser action" });
  const session = browserSessionManager.get(req.params.id);
  if (!session) return res.status(404).json({ error: "Session not found or expired" });
  try {
    if (parsed.data.action === "click") {
      await session.page.mouse.click(parsed.data.x, parsed.data.y);
    } else if (parsed.data.action === "type") {
      await session.page.keyboard.type(parsed.data.text, { delay: 8 });
    } else {
      await session.page.keyboard.press(parsed.data.key);
    }
    await session.page.waitForTimeout(150);
    const meta = await browserSessionManager.captureScreenshot(req.params.id);
    res.json(meta);
  } catch (error) {
    logAutomationFailure("interactive-session", error);
    res.status(409).json({ error: "The browser action could not be completed. Refresh the session and try again." });
  }
}));

app.post("/automate/session/:id/continue", exclusiveSessionAction(async (req, res) => {
  const session = browserSessionManager.get(req.params.id);
  const context = sessionContexts.get(req.params.id);
  if (!session || !context) return res.status(404).json({ error: "Session not found or expired" });
  if (submissionAttempted(session.page)) return res.status(409).json({ error: "Check the previous submission in the portal before continuing." });
  try {
    const result = await detectAndFillForm(session.page, context.platform, context.resume, context.job, context.attachment, context.autoSubmit, session.meta.applicationUrl, context.coverLetterAttachment);
    const screenshot = await session.page.screenshot({ fullPage: false, timeout: 8000 });
    const status = result.blockedReason === "CAPTCHA" ? "BLOCKED_CAPTCHA"
      : result.blockedReason === "MFA" ? "BLOCKED_MFA"
      : result.blockedReason === "USER_INPUT" ? "BLOCKED_USER_INPUT"
      : result.unresolvedRequiredFields.length > 0 ? "BLOCKED_REQUIRED_FIELDS"
      : result.submitConfirmed ? "SUBMITTED"
      : result.submitAttempted ? "SUBMISSION_UNVERIFIED" : "AWAITING_REVIEW";
    const meta = browserSessionManager.updateMeta(req.params.id, {
      status, detectedFields: result.detectedFields, screenshotBase64: screenshot.toString("base64"),
      pagesVisited: (session.meta.pagesVisited ?? 1) + result.pagesVisited,
      unresolvedRequiredFields: result.unresolvedRequiredFields, message: result.message,
    });
    if (status === "SUBMITTED") { await browserSessionManager.closeSession(req.params.id, "SUBMITTED"); sessionContexts.delete(req.params.id); }
    res.json(meta);
  } catch (error) {
    logAutomationFailure("continue-session", error);
    res.status(500).json({ code: "AUTOMATION_CONTINUE_FAILED", error: "Could not continue the application form. Review the current page and try again." });
  }
}));

/**
 * Manual submit endpoint for a user-reviewed session. Opt-in Beast Mode submissions are
 * attempted inside detectAndFillForm only after the core API has checked the user's preference,
 * employer allowlist and daily cap. This endpoint remains available for explicit review flows.
 */
app.post("/automate/session/:id/submit", exclusiveSessionAction(async (req, res) => {
  const session = browserSessionManager.get(req.params.id);
  if (!session) return res.status(404).json({ error: "Session not found or expired" });
  if (session.meta.status !== "AWAITING_REVIEW") {
    return res.status(409).json({ error: `Cannot submit from status ${session.meta.status}` });
  }
  if (!sessionContexts.has(req.params.id) || submissionAttempted(session.page)) {
    return res.status(409).json({ error: "This session cannot submit another application." });
  }
  const contexts = [session.page, ...session.page.frames().filter(frame => frame !== session.page.mainFrame())];
  let invalidRequired = 0;
  for (const context of contexts) {
    invalidRequired += await context.locator("input:required,select:required,textarea:required")
      .evaluateAll(els => els.filter(el => !(el as HTMLInputElement).checkValidity()).length).catch(() => 0);
    const requiredConsent = await context.locator('input[type="checkbox"]:required:not(:checked)').count().catch(() => 0);
    if (requiredConsent > 0) return res.status(422).json({ error: "A required consent/declaration checkbox needs your review and explicit action." });
  }
  if (invalidRequired > 0) return res.status(422).json({ error: `${invalidRequired} required field(s) still need attention` });

  const config = PLATFORM_CONFIGS[session.meta.platform];
  try {
    let clicked = false;
    let confirmed = false;
    for (const context of contexts) {
      for (const selector of config.submitButtonSelectors) {
        const button = context.locator(selector).first();
        if ((await button.count()) > 0 && await button.isVisible().catch(() => false) && await button.isEnabled().catch(() => false)) {
          confirmed = await submitAndCheckReceipt(session.page, context, button); clicked = true; break;
        }
      }
      if (clicked) break;
      const genericButtons = context.locator('button, input[type="submit"], [role="button"]');
      const count = Math.min(await genericButtons.count(), 150);
      for (let i = 0; i < count; i++) {
        const candidate = genericButtons.nth(i);
        const label = ((await candidate.innerText().catch(() => "")) || (await candidate.getAttribute("value")) || (await candidate.getAttribute("aria-label")) || "").trim();
        if (/^(submit|submit application|send application|finish application|apply now)$/i.test(label) &&
            await candidate.isVisible().catch(() => false) && await candidate.isEnabled().catch(() => false)) {
          confirmed = await submitAndCheckReceipt(session.page, context, candidate); clicked = true; break;
        }
      }
      if (clicked) break;
    }
    if (!clicked) {
      return res.status(422).json({ error: "Could not find a submit button automatically — please complete submission manually." });
    }

    const screenshotBuffer = await session.page.screenshot({ fullPage: false, timeout: 8000 });
    const meta = browserSessionManager.updateMeta(req.params.id, {
      status: confirmed ? "SUBMITTED" : "SUBMISSION_UNVERIFIED",
      screenshotBase64: screenshotBuffer.toString("base64"),
      message: confirmed
        ? "The application portal displayed a submission confirmation. Save this screenshot for your records."
        : "The submit control was clicked, but the portal did not display a recognizable confirmation. Verify the application status on the employer site before marking it as applied.",
    });
    if (confirmed) {
      await browserSessionManager.closeSession(req.params.id, "SUBMITTED");
      sessionContexts.delete(req.params.id);
    }
    res.json(meta);
  } catch (error) {
    logAutomationFailure("submit-session", error);
    if (submissionAttempted(session.page)) {
      return res.json(browserSessionManager.updateMeta(req.params.id, {
        status: "SUBMISSION_UNVERIFIED", message: "Submission was attempted. Check the employer portal for its receipt.",
      }));
    }
    res.status(500).json({ code: "AUTOMATION_SUBMIT_FAILED", error: "The application could not be submitted automatically. Verify the employer page before retrying." });
  }
}));

app.post("/automate/session/:id/discard", exclusiveSessionAction(async (req, res) => {
  await browserSessionManager.closeSession(req.params.id, "EXPIRED");
  sessionContexts.delete(req.params.id);
  profileAttachments.delete(req.params.id);
  res.status(204).send();
}));

app.get("/health", (_req, res) => res.json({ status: "ok" }));

const PORT = Number(process.env.PORT ?? 3100);
const server = app.listen(PORT, process.env.JOBOS_DESKTOP_BROWSER ? "127.0.0.1" : "0.0.0.0", () => {
  const address = server.address();
  const actualPort = typeof address === "object" && address ? address.port : PORT;
  console.log(`JobOS automation service listening on port ${actualPort}`);
  if (process.env.JOBOS_DESKTOP_BROWSER) console.log(`JOBOS_AUTOMATION_PORT=${actualPort}`);
});
