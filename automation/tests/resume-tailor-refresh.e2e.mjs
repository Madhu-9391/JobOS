import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { baseUrl, registerE2eUser } from "./e2e-support.mjs";

const user = await registerE2eUser("JobOS Resume Refresh E2E User");
try {
  let tailorRequests = 0;
  user.page.on("request", (request) => {
    if (request.method() === "POST" && request.url().includes("/api/resumes/tailor")) {
      tailorRequests++;
    }
  });

  const jobId = randomUUID();
  await user.page.goto(`${baseUrl}/tailor/${jobId}`);
  await user.page.getByRole("heading", { name: "Tailored resume" }).waitFor();
  await user.page.getByRole("button", { name: "Generate tailored resume" }).waitFor();
  await user.page.reload();
  await user.page.getByRole("button", { name: "Generate tailored resume" }).waitFor();

  assert.equal(tailorRequests, 0, "opening or refreshing the page must not trigger a new paid/expensive AI tailoring run");
  console.log("PASS: opening and refreshing the tailoring page does not start a new tailoring request.");
} finally {
  await user.close();
}
