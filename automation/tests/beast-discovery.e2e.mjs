import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";
import { chromium } from "playwright";

const origin = "http://localhost:8080";
const browser = await chromium.launch({ channel: "msedge" });
try {
  const page = await browser.newPage();
  let started = false;
  let historyPolls = 0;
  const run = {
    id: "fixture", status: "DISCOVERING", jobsScanned: 0, jobsQueuedForTailoring: 0,
    applicationsCreated: 0, applicationsSubmitted: 0, referralsDrafted: 0,
    startedAt: new Date().toISOString(), errors: [],
  };
  await page.route("**/*", async route => {
    const url = new URL(route.request().url());
    if (url.origin !== origin) return route.abort();
    if (url.pathname === "/api/auth/refresh") {
      return route.fulfill({ json: { accessToken: "fixture", user: { id: "fixture", role: "USER" } } });
    }
    if (url.pathname === "/api/automation-preferences") return route.fulfill({ json: { autoSubmitApplications: false } });
    if (url.pathname === "/api/beast-mode/config") {
      return route.fulfill({ json: { enabled: false, atsThreshold: 75, maxApplicationsPerDay: 5 } });
    }
    if (url.pathname === "/api/beast-mode/run") {
      assert.equal(started, false);
      assert.deepEqual(route.request().postDataJSON(), { atsThreshold: 86, maxApplicationsPerDay: 2 });
      started = true;
      return route.fulfill({ json: run });
    }
    if (url.pathname === "/api/beast-mode/runs") {
      if (!started) return route.fulfill({ json: [] });
      historyPolls++;
      return route.fulfill({ json: [historyPolls === 1 ? run : {
        ...run, status: "FAILED", errors: [{ error: "Fixture source timed out" }],
      }] });
    }
    if (url.pathname.startsWith("/api/")) return route.fulfill({ json: [] });
    const path = url.pathname === "/beast-mode" ? "/index.html" : url.pathname;
    if (path !== "/index.html" && !/^\/assets\/[\w.-]+$/.test(path)) return route.abort();
    return route.fulfill({ path: fileURLToPath(new URL("../../frontend/dist" + path, import.meta.url)) });
  });
  await page.goto(origin + "/beast-mode");
  const button = page.getByRole("button", { name: "Start Beast Mode" });
  const limits = page.getByRole("spinbutton");
  await limits.nth(0).fill("86");
  await limits.nth(1).fill("0");
  assert.equal(await button.isDisabled(), true);
  await limits.nth(1).fill("2");
  await button.click();
  await page.getByText("DISCOVERING", { exact: true }).waitFor();
  await page.getByText("Fixture source timed out", { exact: true }).waitFor();
  await page.getByText("FAILED", { exact: true }).waitFor();
  assert.ok(historyPolls >= 2);
  console.log("Edge verified one-click limits, discovery polling and source failure details.");
} finally {
  await browser.close();
}
