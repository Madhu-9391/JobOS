import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { mkdirSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { chromium } from "playwright";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
export const baseUrl = process.env.JOBOS_FRONTEND_URL ?? "http://localhost:5173";
const apiBase = (process.env.JOBOS_PUBLIC_BASE_URL ?? "http://127.0.0.1:28080").replace("localhost", "127.0.0.1");
const evidenceDir = process.env.JOBOS_EVIDENCE_DIR;
if (evidenceDir) mkdirSync(evidenceDir, { recursive: true });

export async function registerE2eUser(name, { uploadResume = true } = {}) {
  const browser = await chromium.launch({ headless: true });
  const context = await browser.newContext();
  if (evidenceDir) await context.tracing.start({ screenshots: true, snapshots: true });
  const page = await context.newPage();
  const email = `jobos-e2e-${randomUUID()}@example.test`;
  const password = `E2e-${randomUUID()}-9`;

  try {
    await page.goto(`${baseUrl}/register`);
    await page.getByLabel("Full name").fill(name);
    await page.getByLabel("Email").fill(email);
    await page.getByLabel("Password").fill(password);
    const responsePromise = page.waitForResponse((response) =>
      response.url().includes("/api/auth/register") && response.request().method() === "POST");
    await page.getByRole("button", { name: "Create account" }).click();
    const response = await responsePromise;
    assert.equal(response.status(), 200, "account registration should succeed");
    const { accessToken } = await response.json();
    assert.ok(accessToken, "registration should provide an authenticated session");
    await page.waitForURL(/\/dashboard/);

    if (uploadResume) {
      const resumeResponse = await fetch(`${apiBase}/api/resumes/master`, {
        method: "POST",
        headers: { Authorization: `Bearer ${accessToken}`, "Content-Type": "application/json" },
        body: JSON.stringify({ rawText: "Master resume for recovery testing with sufficient length to pass validation constraints." }),
      });
      const resumeText = await resumeResponse.text();
      assert.equal(resumeResponse.status, 200, `master resume upload failed: ${resumeText}`);
    }

    return {
      browser,
      page,
      email,
      token: accessToken,
        async close() {
          try {
            if (evidenceDir) {
              const slug = `${process.env.JOBOS_TEST_PROJECT ?? "jobos"}-${randomUUID().slice(0, 8)}`;
              await page.screenshot({ path: resolve(evidenceDir, `${slug}.png`), fullPage: true }).catch(() => undefined);
              await context.tracing.stop({ path: resolve(evidenceDir, `${slug}-trace.zip`) }).catch(() => undefined);
            }
            runSql(`
            BEGIN;
            DELETE FROM audit_logs WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM cover_letters WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM applications WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM saved_jobs WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM job_matches WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM chat_messages WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM career_memory WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM career_outcomes WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM career_agent_tasks WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM career_agent_runs WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM referral_emails WHERE contact_id IN (SELECT id FROM contacts WHERE user_id IN (SELECT id FROM users WHERE email = '${email}'));
            DELETE FROM contacts WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM notifications WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM cover_letters WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM interview_prep WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM resumes WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM beast_mode_runs WHERE user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM jobs WHERE owner_user_id IN (SELECT id FROM users WHERE email = '${email}');
            DELETE FROM users WHERE email = '${email}';
            COMMIT;
          `);
        } finally {
          await browser.close();
        }
      },
    };
  } catch (error) {
    await browser.close();
    throw error;
  }
}

export async function api(page, token, method, path, body) {
  const response = await fetch(`${apiBase}${path}`, {
    method,
    headers: {
      Authorization: `Bearer ${token}`,
      ...(body === undefined ? {} : { "Content-Type": "application/json" }),
    },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  const text = await response.text();
  if (response.status < 200 || response.status >= 300) {
    throw new Error(`${method} ${path} failed (${response.status}): ${text}`);
  }
  return text ? JSON.parse(text) : null;
}

export function runSql(sql) {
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
