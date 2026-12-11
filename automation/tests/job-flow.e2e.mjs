import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { chromium } from "playwright";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const baseUrl = process.env.JOBOS_FRONTEND_URL ?? "http://localhost:5173";
const email = `jobos-e2e-${randomUUID()}@example.test`;
const otherEmail = `jobos-e2e-other-${randomUUID()}@example.test`;
const titlePrefix = `E2E-${randomUUID().slice(0, 8)}`;
const password = `E2e-${randomUUID()}-9`;
const browser = await chromium.launch({ headless: true });
const context = await browser.newContext();
const page = await context.newPage();

async function api(token, method, path, body) {
  const result = await page.evaluate(async ({ method, path, body, token }) => {
    const response = await fetch(path, {
      method,
      headers: {
        Authorization: `Bearer ${token}`,
        ...(body === undefined ? {} : { "Content-Type": "application/json" }),
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    return { status: response.status, text: await response.text() };
  }, { method, path, body, token });

  if (result.status < 200 || result.status >= 300) {
    throw new Error(`${method} ${path} failed (${result.status}): ${result.text}`);
  }
  return result.text ? JSON.parse(result.text) : null;
}

function runSql(sql) {
  const result = spawnSync(
    "docker",
    ["compose", ...(process.env.JOBOS_TEST_COMPOSE_FILE ? ["-f", process.env.JOBOS_TEST_COMPOSE_FILE, "-p", process.env.JOBOS_TEST_PROJECT ?? "jobos-acceptance"] : []), "exec", "-T", "postgres", "sh", "-c", 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At'],
    { cwd: root, input: sql, encoding: "utf8" },
  );
  if (result.status !== 0) {
    throw new Error(`PostgreSQL validation failed: ${result.stderr || result.stdout}`);
  }
  return result.stdout.trim();
}

try {
  await page.goto(`${baseUrl}/register`);
  await page.getByLabel("Full name").fill("JobOS E2E User");
  await page.getByLabel("Email").fill(email);
  await page.getByLabel("Password").fill(password);
  const registerResponsePromise = page.waitForResponse((response) =>
    response.url().includes("/api/auth/register") && response.request().method() === "POST");
  await page.getByRole("button", { name: "Create account" }).click();
  const registerResponse = await registerResponsePromise;
  assert.equal(registerResponse.status(), 200, "account registration should succeed");
  const { accessToken } = await registerResponse.json();
  assert.ok(accessToken, "registration should provide an authenticated session");
  await page.waitForURL(/\/dashboard/);
  await page.getByRole("navigation", { name: "Primary navigation" }).waitFor();
  await page.getByRole("link", { name: "Jobs", exact: true }).waitFor();
  await page.getByRole("link", { name: "Discovery", exact: true }).waitFor();
  await page.getByRole("button", { name: "Notifications" }).waitFor();

  const jobs = [];
  for (let index = 1; index <= 10; index += 1) {
    jobs.push(await api(accessToken, "POST", "/api/jobs/manual", {
      title: `${titlePrefix} Software Engineer ${index}`,
      company: `E2E Company ${index}`,
      description: `Integration workflow fixture ${index}. Build and support production software.`,
      applyUrl: `https://example.test/jobs/${randomUUID()}`,
    }));
  }

  const catalog = await api(accessToken, "GET", "/api/jobs?size=100&sort=title&direction=asc");
  assert.equal(catalog.totalElements, 10, "all ten persisted jobs should be visible in the catalog");
  const firstJob = catalog.content.find((item) => item.title === jobs[0].title);
  assert.ok(firstJob, "the API catalog should include the persisted job");
  assert.equal(firstJob.scored, false, "jobs must remain visible when optional ATS scoring is absent");

  const searched = await api(accessToken, "GET", `/api/jobs?size=100&search=${encodeURIComponent(titlePrefix)}`);
  assert.equal(searched.totalElements, 10, "catalog search should match all ten seeded jobs");
  const otherContext = await browser.newContext();
  const otherPage = await otherContext.newPage();
  await otherPage.goto(`${baseUrl}/register`);
  await otherPage.getByLabel("Full name").fill("JobOS E2E Isolation User");
  await otherPage.getByLabel("Email").fill(otherEmail);
  await otherPage.getByLabel("Password").fill(password);
  const otherRegisterPromise = otherPage.waitForResponse((response) =>
    response.url().includes("/api/auth/register") && response.request().method() === "POST");
  await otherPage.getByRole("button", { name: "Create account" }).click();
  const otherRegisterResponse = await otherRegisterPromise;
  assert.equal(otherRegisterResponse.status(), 200, "second account registration should succeed");
  const otherToken = (await otherRegisterResponse.json()).accessToken;
  const isolatedJobs = await otherPage.evaluate(async ({ token, prefix }) => {
    const response = await fetch(`/api/jobs?size=100&search=${encodeURIComponent(prefix)}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    return { status: response.status, data: await response.json() };
  }, { token: otherToken, prefix: titlePrefix });
  assert.equal(isolatedJobs.status, 200);
  assert.equal(isolatedJobs.data.totalElements, 0, "another account must not see the first user's private jobs");
  await otherContext.close();

  const firstPage = await api(accessToken, "GET", "/api/jobs?size=3&sort=title&direction=asc&page=0");
  const secondPage = await api(accessToken, "GET", "/api/jobs?size=3&sort=title&direction=asc&page=1");
  assert.equal(firstPage.content.length, 3);
  assert.equal(firstPage.totalPages, 4);
  assert.notDeepEqual(
    firstPage.content.map((item) => item.jobId),
    secondPage.content.map((item) => item.jobId),
    "pagination should return distinct jobs on successive pages",
  );

  await api(accessToken, "PUT", `/api/jobs/${firstJob.jobId}/saved`);
  const saved = await api(accessToken, "GET", "/api/jobs?savedOnly=true&size=100");
  assert.equal(saved.totalElements, 1, "saved-job filtering should reflect the persisted save");

  const application = await api(accessToken, "POST", "/api/applications", { jobId: firstJob.jobId });
  assert.equal(application.jobId, firstJob.jobId, "application must retain its job relationship");
  const updated = await api(accessToken, "PATCH", `/api/applications/${application.id}/stage`, {
    stage: "TECHNICAL",
    note: "E2E status transition",
  });
  assert.equal(updated.stage, "TECHNICAL", "application stage should persist");
  const applications = await api(accessToken, "GET", "/api/applications");
  assert.equal(applications.length, 1);
  assert.equal(applications[0].stage, "TECHNICAL");
  const dashboard = await api(accessToken, "GET", "/api/analytics/dashboard");
  assert.equal(dashboard.totalApplications, 1);
  assert.equal(dashboard.applicationsByStage.TECHNICAL, 1);

  const unauthorized = await page.evaluate(async () => (await fetch("/api/jobs")).status);
  assert.equal(unauthorized, 401, "jobs API should reject requests without an access token");

  await page.goto(`${baseUrl}/jobs`);
  await page.getByRole("heading", { name: "Jobs" }).waitFor();
  const searchInput = page.getByRole("textbox", { name: "Search jobs" });
  await searchInput.fill(jobs[0].title);
  await page.getByText(jobs[0].title, { exact: true }).waitFor();
  await page.getByRole("button", { name: "Unsave" }).waitFor();
  await page.getByRole("link", { name: "Tracked in Applications" }).waitFor();
  await page.reload();
  await page.getByText(jobs[0].title, { exact: true }).waitFor();
  const unsaveButton = page.getByRole("button", { name: "Unsave" });
  await unsaveButton.click();
  await unsaveButton.waitFor({ state: "detached" });
  const afterUnsave = await api(accessToken, "GET", "/api/jobs?savedOnly=true&size=100");
  assert.equal(afterUnsave.totalElements, 0, "unsaving should persist and update the catalog filter");

  await page.goto(`${baseUrl}/applications`);
  await page.getByRole("heading", { name: "Application tracker" }).waitFor();
  await page.getByText(jobs[0].title, { exact: true }).waitFor();
  await page.getByText("Technical (1)").waitFor();

  const persisted = runSql(`
    SELECT
      (SELECT count(*) FROM jobs j JOIN users u ON u.id = j.owner_user_id
       WHERE u.email = '${email}' AND j.title LIKE '${titlePrefix}%')::text || '|' ||
      (SELECT count(*) FROM saved_jobs s JOIN users u ON u.id = s.user_id
       WHERE u.email = '${email}')::text || '|' ||
      (SELECT count(*) FROM applications a JOIN users u ON u.id = a.user_id
       WHERE u.email = '${email}' AND a.stage = 'TECHNICAL')::text;
  `);
  assert.equal(persisted, "10|0|1", "database records must match the API and visible state after unsaving");
  console.log("PASS: registration, ten-job persistence, search, sort, pagination, save/unsave, application stage, dashboard, refresh, authorization, PostgreSQL read-back.");
} finally {
  runSql(`
    BEGIN;
    DELETE FROM audit_logs WHERE user_id IN (SELECT id FROM users WHERE email IN ('${email}', '${otherEmail}'));
    DELETE FROM applications WHERE user_id IN (SELECT id FROM users WHERE email IN ('${email}', '${otherEmail}'));
    DELETE FROM saved_jobs WHERE user_id IN (SELECT id FROM users WHERE email IN ('${email}', '${otherEmail}'));
    DELETE FROM job_matches WHERE user_id IN (SELECT id FROM users WHERE email IN ('${email}', '${otherEmail}'));
    DELETE FROM jobs WHERE owner_user_id IN (SELECT id FROM users WHERE email IN ('${email}', '${otherEmail}'));
    DELETE FROM users WHERE email IN ('${email}', '${otherEmail}');
    COMMIT;
  `);
  await browser.close();
}
