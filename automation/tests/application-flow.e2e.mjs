import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { api, baseUrl, registerE2eUser, runSql } from "./e2e-support.mjs";

const user = await registerE2eUser("JobOS Application E2E User", { uploadResume: false });
const title = `E2E Application ${randomUUID().slice(0, 8)}`;

try {
  const job = await api(user.page, user.token, "POST", "/api/jobs/manual", {
    title,
    company: "Application E2E Company",
    description: "Persist a job before tracking its application.",
    applyUrl: `https://example.test/jobs/${randomUUID()}`,
  });
  const catalog = await api(user.page, user.token, "GET", `/api/jobs?search=${encodeURIComponent(title)}`);
  const catalogJob = catalog.content.find((item) => item.title === title);
  assert.ok(catalogJob, "the persisted job should be available to the catalog");
  const application = await api(user.page, user.token, "POST", "/api/applications", { jobId: catalogJob.jobId });
  assert.equal(application.jobId, catalogJob.jobId);

  const updated = await api(user.page, user.token, "PATCH", `/api/applications/${application.id}/stage`, {
    stage: "TECHNICAL",
    note: "Application workflow regression",
  });
  assert.equal(updated.stage, "TECHNICAL");

  const applications = await api(user.page, user.token, "GET", "/api/applications");
  assert.equal(applications.length, 1);
  assert.equal(applications[0].jobId, catalogJob.jobId);
  assert.equal(applications[0].stage, "TECHNICAL");
  const dashboard = await api(user.page, user.token, "GET", "/api/analytics/dashboard");
  assert.equal(dashboard.totalApplications, 1);
  assert.equal(dashboard.applicationsByStage.TECHNICAL, 1);

  const unauthorized = await user.page.evaluate(async () => (await fetch("/api/applications")).status);
  assert.equal(unauthorized, 401);

  assert.equal(runSql(`
    SELECT count(*)::text || '|' || max(a.stage::text)
    FROM applications a JOIN users u ON u.id = a.user_id
    WHERE u.email = '${user.email}' AND a.job_id = '${catalogJob.jobId}';
  `), "1|TECHNICAL", "application relationship and stage must be persisted in PostgreSQL");

  await user.page.goto(`${baseUrl}/applications`);
  await user.page.getByRole("heading", { name: "Application tracker" }).waitFor();
  await user.page.getByText(title, { exact: true }).waitFor();
  await user.page.getByText("Technical (1)").waitFor();
  console.log("PASS: create job, track and update application, verify dashboard and browser state, reject unauthenticated access, and read persisted relationship/status.");
} finally {
  await user.close();
}
