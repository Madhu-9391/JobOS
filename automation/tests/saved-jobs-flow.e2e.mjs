import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { api, baseUrl, registerE2eUser, runSql } from "./e2e-support.mjs";

const user = await registerE2eUser("JobOS Saved Jobs E2E User", { uploadResume: false });
const title = `E2E Saved Job ${randomUUID().slice(0, 8)}`;

try {
  const job = await api(user.page, user.token, "POST", "/api/jobs/manual", {
    title,
    company: "Saved Jobs E2E Company",
    description: "Persist a job and verify saved-state behavior.",
    applyUrl: `https://example.test/jobs/${randomUUID()}`,
  });
  const catalog = await api(user.page, user.token, "GET", `/api/jobs?search=${encodeURIComponent(title)}`);
  const catalogJob = catalog.content.find((item) => item.title === title);
  assert.ok(catalogJob, "the persisted job should be available to the catalog");
  await api(user.page, user.token, "PUT", `/api/jobs/${catalogJob.jobId}/saved`);

  const saved = await api(user.page, user.token, "GET", "/api/jobs?savedOnly=true&size=100");
  assert.equal(saved.totalElements, 1);
  assert.equal(saved.content[0].jobId, catalogJob.jobId);
  assert.equal(runSql(`
    SELECT count(*)::text
    FROM saved_jobs s JOIN users u ON u.id = s.user_id
    WHERE u.email = '${user.email}' AND s.job_id = '${catalogJob.jobId}';
  `), "1", "saved state must be stored for the current user");

  const unauthorized = await user.page.evaluate(async () => (await fetch("/api/jobs")).status);
  assert.equal(unauthorized, 401);

  await user.page.goto(`${baseUrl}/jobs`);
  await user.page.getByRole("heading", { name: "Jobs" }).waitFor();
  await user.page.getByRole("textbox", { name: "Search jobs" }).fill(title);
  await user.page.getByText(title, { exact: true }).waitFor();
  const unsaveButton = user.page.getByRole("button", { name: "Unsave" });
  await unsaveButton.waitFor();
  await unsaveButton.click();
  await unsaveButton.waitFor({ state: "detached" });

  const afterUnsave = await api(user.page, user.token, "GET", "/api/jobs?savedOnly=true&size=100");
  assert.equal(afterUnsave.totalElements, 0);
  assert.equal(runSql(`
    SELECT count(*)::text
    FROM saved_jobs s JOIN users u ON u.id = s.user_id
    WHERE u.email = '${user.email}' AND s.job_id = '${catalogJob.jobId}';
  `), "0", "unsaving must persist and update the catalog filter");

  await user.page.reload();
  await user.page.getByText(title, { exact: true }).waitFor();
  console.log("PASS: persist a job save, verify filtered catalog and visible UI, unsave across API/database, refresh, and reject unauthenticated access.");
} finally {
  await user.close();
}
