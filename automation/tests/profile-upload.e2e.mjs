import assert from "node:assert/strict";
import { chromium } from "playwright";
import { attachProfileResume } from "../dist/profileResumeUpload.js";
import { detectAndFillForm } from "../dist/formDetector.js";

const browser = await chromium.launch({ ...(process.env.JOBOS_TEST_BROWSER_CHANNEL ? { channel: process.env.JOBOS_TEST_BROWSER_CHANNEL } : {}), headless: true });
try {
  const page = await browser.newPage();
  const pdf = { fileName: "tailored.pdf", mimeType: "application/pdf", base64: Buffer.from("%PDF-test").toString("base64") };
  // Fulfill all navigation locally, including the simulated third-party redirect.
  await page.route("**/*", route => route.fulfill({ contentType: "text/html", body:
    '<label>Resume<input type="file" hidden></label><output></output>' }));
  for (const platform of ["naukri", "wellfound"]) {
    await page.goto(`https://www.${platform}.com/profile`);
    await page.locator("input").evaluate(input => input.addEventListener("change", () => {
      document.querySelector("output").textContent = "Resume uploaded successfully";
    }));
    assert.equal(await attachProfileResume(page, platform, pdf), true);
    assert.deepEqual(await page.locator("input").evaluate(async input => [input.files[0].name, await input.files[0].text()]), ["tailored.pdf", "%PDF-test"]);
    assert.equal(await attachProfileResume(page, platform, pdf), false);
    await page.locator("body").evaluate(body => body.insertAdjacentHTML("beforeend", '<input type="file" name="resume">'));
    await assert.rejects(attachProfileResume(page, platform, pdf), /unique resume/);
  }
  await page.goto("https://unrelated.example/profile");
  await assert.rejects(attachProfileResume(page, "wellfound", pdf), /selected platform/);
  assert.equal(await page.locator("input").evaluate(input => input.files.length), 0);
  console.log("Verified profile document selection, fresh upload receipts, ambiguous controls, and redirected sessions.");
  for (const confirmUpload of [true, false]) {
    const context = await browser.newContext();
    try {
      await context.route("**/*", route => {
        const url = new URL(route.request().url());
        if (url.origin !== "https://wellfound.com") return route.abort();
        const profile = '<label>Resume<input type="file"></label><output></output>' +
          '<script>document.querySelector("input").onchange=e=>{localStorage.resume=e.target.files[0].name;' +
          (confirmUpload ? 'document.querySelector("output").textContent="Resume saved successfully";' : '') + '}</script>';
        const job = '<a href="/candidate/profile">My profile</a><button>Submit application</button><p></p>' +
          '<script>const resumeOnLoad=localStorage.resume;document.querySelector("button").onclick=()=>{' +
          'sessionStorage.submitted=resumeOnLoad;document.querySelector("p").textContent="Application submitted successfully."}</script>';
        return route.fulfill({ contentType: "text/html", body: url.pathname === "/candidate/profile" ? profile : job });
      });
      const application = await context.newPage();
      await application.goto("https://wellfound.com/jobs/example");
      const redirected = await detectAndFillForm(application, "unknown", { fullName: "Candidate", email: "test@example.com", skills: [], rawText: "" },
        { title: "Developer", company: "Example", description: "Java" }, pdf, true, "https://another.example/job");
      assert.equal(redirected.blockedReason, "USER_INPUT");
      assert.equal(await application.evaluate(() => localStorage.getItem("resume")), null);
      const result = await detectAndFillForm(application, "unknown", { fullName: "Candidate", email: "test@example.com", skills: [], rawText: "" },
        { title: "Developer", company: "Example", description: "Java" }, pdf, true);
      assert.equal(result.submitAttempted, confirmUpload);
      assert.equal(result.submitConfirmed, confirmUpload);
      assert.equal(await application.evaluate(() => sessionStorage.getItem("submitted")), confirmUpload ? pdf.fileName : null);
    } finally {
      await context.close();
    }
  }
  console.log("Verified application continuation with the refreshed profile resume and a checkpoint for missing confirmation.");
} finally {
  await browser.close();
}
