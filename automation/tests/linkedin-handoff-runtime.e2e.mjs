import assert from "node:assert/strict";
import { api, baseUrl, registerE2eUser, runSql } from "./e2e-support.mjs";

assert.equal(process.env.JOBOS_TEST_PROJECT, "jobos-v52-qa");
assert.equal(process.env.JOBOS_PUBLIC_BASE_URL, "http://127.0.0.1:28452");
assert.equal(baseUrl, "http://localhost:25452");
assert.ok(process.env.JOBOS_TEST_COMPOSE_FILE);

const user = await registerE2eUser("LinkedIn handoff QA", { uploadResume: false });
const req = (method, path, body) => api(user.page, user.token, method, path, body);
const postingId = "9900" + Date.now();
const job = {
  title: "QA Java Developer",
  company: "LinkedIn handoff fixture",
  description: "Build Spring Boot services with Java, PostgreSQL, and Git.",
  applyUrl: `https://www.linkedin.com/jobs/view/${postingId}/?trackingId=fixture`,
};
const canonicalUrl = `https://www.linkedin.com/jobs/view/${postingId}/`;

try {
  await user.page.route(/https?:\/\/[^/]*linkedin\.com\//, route => route.abort());
  await req("PUT", "/api/jobs/target-titles", { titles: ["Java Developer"] });
  await user.page.goto(baseUrl + "/jobs");
  await user.page.getByText("Import a LinkedIn job", { exact: true }).click();
  const roleSearch = user.page.getByRole("link", { name: "Java Developer", exact: true });
  assert.equal(await roleSearch.getAttribute("href"), "https://www.linkedin.com/jobs/search/?keywords=Java%20Developer");
  await user.page.getByLabel("LinkedIn posting URL").fill(job.applyUrl);
  await user.page.getByLabel("Job title", { exact: true }).fill(job.title);
  await user.page.getByLabel("Employer", { exact: true }).fill(job.company);
  await user.page.getByLabel("Job description").fill(job.description);

  const [saved] = await Promise.all([
    user.page.waitForResponse(response => response.url().endsWith("/api/jobs/linkedin") && response.request().method() === "POST"),
    user.page.getByRole("button", { name: "Save LinkedIn job" }).click(),
  ]);
  assert.equal(saved.status(), 200, await saved.text());
  const original = await saved.json();
  assert.equal(original.applyUrl, canonicalUrl);
  await user.page.waitForURL(`${baseUrl}/tailor/${original.jobId}`);
  await user.page.getByRole("heading", { name: "Tailored resume" }).waitFor();

  const [duplicate, concurrent] = await Promise.all([
    req("POST", "/api/jobs/linkedin", { ...job,
      applyUrl: `https://in.linkedin.com/jobs/view/qa-java-developer-${postingId}?refId=fixture` }),
    req("POST", "/api/jobs/linkedin", { ...job, applyUrl: canonicalUrl }),
  ]);
  assert.equal(duplicate.jobId, original.jobId);
  assert.equal(concurrent.jobId, original.jobId);
  assert.equal(runSql(`select count(*) from jobs where source='linkedin' and source_job_id='${postingId}'`), "1");

  const blocked = await fetch(process.env.JOBOS_PUBLIC_BASE_URL + "/api/copilot/session", {
    method: "POST",
    headers: { Authorization: "Bearer " + user.token, "Content-Type": "application/json" },
    body: JSON.stringify({ jobId: original.jobId }),
  });
  assert.ok(blocked.status >= 400);
  assert.equal((await blocked.json()).errorCode, "LINKEDIN_MANUAL_HANDOFF");
  const [tracked] = await Promise.all([
    user.page.waitForResponse(response => response.url().endsWith("/api/applications") && response.request().method() === "POST"),
    user.page.getByRole("button", { name: "Save to application tracker" }).click(),
  ]);
  assert.equal(tracked.status(), 200, await tracked.text());
  const application = await tracked.json();
  assert.equal(application.stage, "PREPARED");
  assert.equal(application.appliedAt, null);

  await user.page.goto(baseUrl + "/applications");
  await user.page.getByText(job.company, { exact: true }).click();
  assert.equal(await user.page.getByRole("link", { name: "Open LinkedIn posting" }).getAttribute("href"), canonicalUrl);
  await user.page.getByRole("button", { name: "I submitted on LinkedIn" }).click();
  await user.page.getByRole("button", { name: "I submitted on LinkedIn" }).waitFor({ state:"detached" });
  const recorded = (await req("GET", "/api/applications")).find(item => item.id === application.id);
  assert.equal(recorded.stage, "APPLIED");
  assert.equal(runSql(`select auto_submission_attempted_at is null from applications where id='${application.id}'`), "t");
  console.log("Verified LinkedIn search links, posting deduplication, manual handoff and explicit submission tracking.");
} finally {
  await user.close();
}
