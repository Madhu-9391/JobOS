import { Admission, BrowserCapacityError } from "./admission.js";
import { CONTROLLED_FIXTURE_HTML, isControlledFixtureUrl } from "./controlledFixture.js";
import { chromium, type BrowserContext, type Page } from "playwright";
import type { Route } from "playwright";
import { readFile } from "node:fs/promises";
import { homedir } from "node:os";
import { join } from "node:path";

export class CurrentBrowserRequiredError extends Error {}
async function endpointFor(channel: string): Promise<string> {
  const configured=process.env.JOBOS_DESKTOP_CDP_URL;
  if (!configured) throw new CurrentBrowserRequiredError("Authorize your existing browser first.");
  if (configured !== "auto") return configured;
  const chrome=channel==="chrome";
  const root=process.platform==="win32"
    ? join(process.env.LOCALAPPDATA || join(homedir(),"AppData","Local"),chrome?"Google":"Microsoft",chrome?"Chrome":"Edge","User Data")
    : process.platform==="darwin"
      ? join(homedir(),"Library","Application Support",...(chrome?["Google","Chrome"]:["Microsoft Edge"]))
      : join(process.env.XDG_CONFIG_HOME || join(homedir(),".config"),chrome?"google-chrome":"microsoft-edge");
  try {
    const data=(await readFile(join(root,"DevToolsActivePort"),"utf8")).trim().split(/\r?\n/);
    const port=Number(data[0]), path=data[1];
    if (!Number.isInteger(port)||port<1||port>65535||!path||!/^\/devtools\/browser(?:\/[A-Za-z0-9_-]+)?$/.test(path))
      throw new Error("Invalid endpoint metadata");
    return "ws://127.0.0.1:"+port+path;
  } catch {
    throw new CurrentBrowserRequiredError("Enable Remote Debugging in chrome://inspect/#remote-debugging or supply an approved loopback endpoint.");
  }
}
import { randomUUID } from "node:crypto";
import type { AutomationSession, SessionStatus } from "./types.js";

const SESSION_TTL_MS = 10 * 60 * 1000; // 10 minutes - a stale abandoned session shouldn't hold a browser open forever

interface LiveSession {
  close: () => Promise<void>;
  page: Page;
  meta: AutomationSession;
}

/**
 * Live Chromium contexts are intentionally short-lived and process-local. The core API persists
 * session ownership and lifecycle metadata in PostgreSQL; if this process restarts, the API can
 * tell the user the browser session expired instead of losing ownership or misattributing it.
 */
class BrowserSessionManager {
  private sessions = new Map<string, LiveSession>();
  private readonly admission = new Admission(process.env.JOBOS_DESKTOP_BROWSER ? Number(process.env.JOBOS_BROWSER_MAX_SESSIONS ?? 4) : Number(process.env.JOBOS_BROWSER_MAX_SESSIONS ?? 2));

  constructor() {
    setInterval(() => this.reapExpired(), 60_000).unref();
  }

  async createSession(
    applicationUrl: string,
    validateUrl: (url: string) => Promise<void>,
    ownerId?: string
  ): Promise<{ id: string; page: Page }> {
    this.reapExpired();
    const release = this.admission.acquire();
    if (!release) throw new BrowserCapacityError("Browser worker at capacity");
    try {
      const channel = process.env.JOBOS_DESKTOP_BROWSER;
      let context: BrowserContext;
      let close: () => Promise<void>;
      let ownedPage: Page | undefined;
      const shared = Boolean(channel);
      if (channel) {
        if (channel !== "chrome" && channel !== "msedge") throw new Error("Unsupported desktop browser");
        if (!ownerId || ownerId !== process.env.JOBOS_DESKTOP_OWNER || !/^[0-9a-f-]{36}$/i.test(ownerId)) {
          throw new Error("Desktop browser belongs to another JobOS account");
        }
        // A browser debugging endpoint must be explicitly enabled/approved by its owner.
        // Do not open a fresh profile, copy cookies or access unrelated tabs.
        const endpoint = await endpointFor(channel);
        let url: URL;
        try { url = new URL(endpoint); } catch { throw new CurrentBrowserRequiredError("Invalid local browser endpoint."); }
        if (!["http:", "ws:"].includes(url.protocol) || !["127.0.0.1","localhost","[::1]"].includes(url.hostname)
            || !url.port || url.username || url.password || url.search || url.hash) {
          throw new CurrentBrowserRequiredError("Browser debugging endpoint must be loopback only.");
        }
        const browser = await chromium.connectOverCDP(endpoint, { timeout: 15000, noDefaults: true })
          .catch(() => { throw new CurrentBrowserRequiredError("Current browser not connected or permission denied."); });
        const existing = browser.contexts()[0];
        if (!existing) {
          await browser.close().catch(() => {});
          throw new CurrentBrowserRequiredError("No authorized existing browser context.");
        }
        context = existing;
        // For a connected Browser, close() disconnects Playwright; never close the shared context.
        let disconnecting: Promise<void> | undefined;
        close = () => {
          if (!disconnecting) disconnecting = Promise.resolve().then(async () => {
            try { if (ownedPage && !ownedPage.isClosed()) await ownedPage.close(); }
            finally { await browser.close(); }
          });
          return disconnecting;
        };
      } else {
        const browser = await chromium.launch({ headless: true });
        close = () => browser.close();
        try {
          context = await browser.newContext({ serviceWorkers: "block" });
        } catch (error) {
          await close();
          throw error;
        }
      }
      try {
        const handleRoute = async (route: Route) => {
          const target = route.request().url();
          if (isControlledFixtureUrl(target)) {
            await route.fulfill({ status: 200, contentType: "text/html", body: CONTROLLED_FIXTURE_HTML });
            return;
          }
          if (target.startsWith("about:") || target.startsWith("data:") || target.startsWith("blob:")) {
            await route.continue();
            return;
          }
          try {
            await validateUrl(target);
            await route.continue();
          } catch {
            await route.abort("blockedbyclient");
          }
        };
        // In a shared browser never install context-wide handlers or touch existing tabs.
        const page = shared ? await context.newPage() : (context.pages()[0] ?? await context.newPage());
        ownedPage = page;
        if (shared) await page.route("**/*", handleRoute);
        else await context.route("**/*", handleRoute);
        await page.goto(applicationUrl, { waitUntil: "domcontentloaded", timeout: 30_000 });

        const id = randomUUID();
        const meta: AutomationSession = {
          id,
          platform: "unknown",
          applicationUrl,
          status: "AWAITING_REVIEW",
          detectedFields: [],
          screenshotBase64: "",
          createdAt: Date.now(),
        };

        const closeAndRelease = async () => {
          try { await close(); } finally { release(); }
        };
        this.sessions.set(id, { close: closeAndRelease, page, meta });
        const cleanup = () => { this.sessions.delete(id); release(); };
        if (shared) page.once("close", () => { cleanup(); void close().catch(() => {}); });
        else context.once("close", cleanup);
        return { id, page };
      } catch (error) {
        // Failed navigation occurs before the session is registered; release Chromium on every path.
        await close().catch(() => {});
        throw error;
      }
    } catch (error) { release(); throw error; }
  }

  get(id: string): LiveSession | undefined {
    return this.sessions.get(id);
  }

  updateMeta(id: string, patch: Partial<AutomationSession>): AutomationSession | null {
    const session = this.sessions.get(id);
    if (!session) return null;
    session.meta = { ...session.meta, ...patch };
    return session.meta;
  }

  /**
   * Return a fresh frame after an explicit user interaction. The screenshot is deliberately
   * kept only in volatile process memory; it is never written to disk or a database.
   */
  async captureScreenshot(id: string): Promise<AutomationSession | null> {
    const session = this.sessions.get(id);
    if (!session) return null;
    const screenshotBase64 = (await session.page.screenshot({ fullPage: false, timeout: 8000 })).toString("base64");
    return this.updateMeta(id, { screenshotBase64 });
  }

  async closeSession(id: string, finalStatus: SessionStatus): Promise<void> {
    const session = this.sessions.get(id);
    if (!session) return;
    this.updateMeta(id, { status: finalStatus });
    await session.close().catch(() => {});
    this.sessions.delete(id);
  }

  private reapExpired(): void {
    const now = Date.now();
    for (const [id, session] of this.sessions.entries()) {
      if (now - session.meta.createdAt > SESSION_TTL_MS || session.page.isClosed()) {
        session.close().catch(() => {});
        this.sessions.delete(id);
      }
    }
  }
}

export const browserSessionManager = new BrowserSessionManager();
