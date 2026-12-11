
import assert from "node:assert/strict";
import { api, baseUrl, registerE2eUser, runSql } from "./e2e-support.mjs";

assert.match(process.env.JOBOS_TEST_PROJECT ?? "", /^jobos-acceptance-[a-z0-9]+$/);
assert.match(baseUrl, /^http:\/\/(?:127\.0\.0\.1|localhost):\d+$/);
assert.match(process.env.JOBOS_PUBLIC_BASE_URL ?? "", /^http:\/\/(?:127\.0\.0\.1|localhost):\d+$/);
assert.ok(process.env.JOBOS_TEST_COMPOSE_FILE);

const user = await registerE2eUser("LaTeX Acceptance Candidate", { uploadResume: false });
const req = (method, path, body) => api(user.page, user.token, method, path, body);
const marker = "Custom layout acceptance marker";
const template = [
  "\\documentclass{article}",
  "\\begin{document}",
  marker + "\\par",
  "{{FULL_NAME}}\\par",
  "{{CONTACT_LINE}}\\par",
  "\\section*{Summary}{{SUMMARY}}",
  "\\section*{Skills}{{SKILLS}}",
  "\\section*{Experience}{{EXPERIENCE}}",
  "\\section*{Education}{{EDUCATION}}",
  "\\end{document}",
].join("\n");

try {
  await req("POST", "/api/resumes/master", {
    rawText: "LaTeX Acceptance Candidate\nSoftware Engineer\nSkills: Java, Spring Boot, PostgreSQL, JUnit, Git.\nExperience: Built Spring Boot services and tested REST APIs using JUnit. Maintained PostgreSQL tables and reviewed code.\nEducation: Bachelor of Computer Science.",
  });
  await user.page.goto(baseUrl + "/resume");
  const section = user.page.getByRole("region", { name: "Custom LaTeX template" });
  await section.locator("input[type=file]").setInputFiles({
    name: "custom-acceptance.tex", mimeType: "application/x-tex", buffer: Buffer.from(template),
  });
  await section.getByText("Using custom-acceptance.tex").waitFor();
  const metadata = await req("GET", "/api/resumes/latex-template");
  assert.equal(metadata.originalFilename, "custom-acceptance.tex");

  const job = await req("POST", "/api/jobs/manual", {
    title: "Java Developer", company: "Acceptance Fixture",
    description: "Develop Spring Boot services using Java, PostgreSQL and Git. Maintain REST APIs and write JUnit tests.",
    applyUrl: "https://example.test/custom-latex-job",
  });
  const id = job.id ?? job.jobId;
  const tailored = await req("POST", "/api/resumes/tailor", { jobId: id });
  const resumeId = tailored.id ?? tailored.resumeId;
  assert.match(resumeId, /^[\da-f-]{36}$/i);

  const tokenHeader = { Authorization: "Bearer " + user.token };
  const origin = process.env.JOBOS_PUBLIC_BASE_URL.replace("localhost", "127.0.0.1");
  const pdf = await fetch(origin + "/api/resumes/" + resumeId + "/content?format=pdf", { headers: tokenHeader });
  assert.equal(pdf.status, 200, "The custom template must produce a downloadable PDF");
  const bytes = Buffer.from(await pdf.arrayBuffer());
  assert.equal(bytes.subarray(0, 4).toString(), "%PDF");

  const form = new FormData();
  form.append("file", new Blob([bytes], { type: "application/pdf" }), "custom-rendered.pdf");
  const extracted = await fetch(origin + "/api/resumes/master/upload", {
    method: "POST", headers: tokenHeader, body: form,
  });
  const result = await extracted.text();
  assert.equal(extracted.status, 200, result);
  const importedId = JSON.parse(result).id;
  assert.match(importedId, /^[\da-f-]{36}$/i);
  const extractedText = runSql("SELECT raw_text FROM resumes WHERE id='" + importedId + "';");
  assert.ok(extractedText.includes(marker), "Rendered PDF must contain text unique to the custom template");

  await section.getByRole("button", { name: "Remove template" }).click();
  await section.getByText("Using custom-acceptance.tex").waitFor({ state: "detached" });
  assert.equal(await req("GET", "/api/resumes/latex-template"), null);
  console.log("Verified custom LaTeX template upload, generated PDF text, and template removal.");
} finally {
  await user.close();
}
