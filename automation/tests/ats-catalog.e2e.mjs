import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";
import { chromium } from "playwright";

// Serve the production frontend in Edge with a deterministic catalog and auth fixture.
const base = process.env.JOBOS_FRONTEND_URL ?? "http://localhost:5173";
const jobs = [49, 50].map(score => ({
  jobId: String(score), title: `Job scoring ${score}`, company: "Example",
  atsScore: score, scored: true, matchedSkills: [], missingSkills: [],
}));
const browser = await chromium.launch({ ...(process.env.JOBOS_TEST_BROWSER_CHANNEL ? { channel: process.env.JOBOS_TEST_BROWSER_CHANNEL } : {}), headless: true });
try {
  const page = await browser.newPage();
  let savedTitles = [];
  const thresholds = [];
  const fallbackSteps = [];
  await page.route("**/*", async route => {
    const url = new URL(route.request().url());
    if (url.origin !== base) return route.abort();
    if (url.pathname === "/api/auth/refresh") {
      return route.fulfill({ json: { accessToken: "fixture", user: { id: "fixture", role: "USER", fullName: "Candidate" } } });
    }
    if (url.pathname === "/api/jobs/target-titles") {
      if (route.request().method() === "PUT") savedTitles = route.request().postDataJSON().titles;
      return route.fulfill({ json: { titles: savedTitles } });
    }
    if (url.pathname === "/api/jobs") {
      const threshold = url.searchParams.get("minAtsScore");
      thresholds.push(threshold);
      const content = jobs.filter(job => job.atsScore >= Number(threshold));
      return route.fulfill({ json: { content, totalElements: content.length, totalPages: 1, number: 0 } });
    }
    if (url.pathname === "/api/discovery/apify") return route.fulfill({ json: { connected: true } });
    if (url.pathname === "/api/discovery/actors/fallback") {
      fallbackSteps.push("provision");
      return route.fulfill({ json: { actorId: "example/jobs", buildId: "build123", status: "SUCCEEDED" } });
    }
    if (url.pathname === "/api/discovery/sources" && route.request().method() === "POST") {
      const source = route.request().postDataJSON();
      assert.deepEqual(source.input.jobTitles, ["Java Developer", "Software Engineer"]);
      fallbackSteps.push("create");
      return route.fulfill({ json: { ...source, id: "fixture-source" } });
    }
    if (url.pathname === "/api/discovery/sources/fixture-source/run") {
      assert.equal(url.searchParams.get("validateBeforeImport"), "true");
      fallbackSteps.push("import");
      return route.fulfill({ json: { status: "REQUESTED" } });
    }
    if (url.pathname === "/api/discovery/title-suggestions") return route.fulfill({ json: ["Java Developer", "Software Engineer"] });
    if (url.pathname === "/api/discovery/actors/inspect") return route.fulfill({ json: {
      actorId: "example/jobs", title: "Fixture Actor", schemaAvailable: true, exampleInput: { query: "Java" },
      inputSchema: { properties: { query: { type: "string" }, roles: {
        type: "array", items: { type: "string", enum: ["java-developer", "software-engineer"] },
      } } },
    } });
    if (url.pathname.startsWith("/api/")) return route.fulfill({ json: [] });
    const path = ["/jobs", "/discovery"].includes(url.pathname) ? "/index.html" : url.pathname;
    if (path !== "/index.html" && !/^\/assets\/[\w.-]+$/.test(path)) return route.abort();
    return route.fulfill({ path: fileURLToPath(new URL("../../frontend/dist" + path, import.meta.url)) });
  });
  await page.goto(base + "/jobs");
  await page.getByText("ATS 50", { exact: true }).waitFor();
  const low = page.getByText("ATS 49", { exact: true });
  assert.equal(await low.count(), 0);
  assert.deepEqual(thresholds, ["50"]);
  assert.equal(await page.getByLabel("Include ATS below 50").count(), 0);
  console.log("Edge verified the Jobs page requests ATS 50 and displays the boundary match.");
  await page.goto(base + "/discovery");
  await page.getByPlaceholder("Paste an Apify Store link").fill("example/jobs");
  await page.getByRole("button", { name: "Inspect Actor and load its settings" }).click();
  await page.getByText("Verified: Fixture Actor").waitFor();
  await page.getByPlaceholder("e.g. Java Developer").fill("Java Developer");
  await page.getByRole("button", { name: "Suggest titles" }).click();
  await page.getByRole("button", { name: "Add Java Developer to target roles" }).click();
  await page.getByRole("button", { name: "Save target roles" }).click();
  await page.getByText("Target roles saved.").waitFor();
  assert.deepEqual(savedTitles, ["Java Developer"]);
  for (const name of ["Java Developer", "Software Engineer", "Java Developer"]) {
    await page.getByRole("button", { name, exact: true }).click();
  }
  assert.deepEqual(JSON.parse(await page.getByLabel("Advanced actor input JSON").inputValue()), {
    query: "Java", roles: ["java-developer", "software-engineer"],
  });
  console.log("Edge verified related title selection and deduplication using the Actor's allowed role values.");
  await page.getByPlaceholder(/Search job scrapers/).fill("unlisted jobs actor");
  await Promise.all([
    page.waitForResponse(response => new URL(response.url()).pathname.endsWith("/fixture-source/run")),
    page.getByRole("button", { name: "Search Apify Store" }).click(),
  ]);
  assert.deepEqual(fallbackSteps, ["provision", "create", "import"]);
  console.log("Edge verified that an empty Store search provisions, previews and imports using the related titles.");
  await page.reload();
  const targets = page.getByLabel("Target roles for Jobs and Beast Mode");
  await page.waitForFunction(() => document.querySelector("textarea")?.value === "Java Developer");
  assert.equal(await targets.inputValue(), "Java Developer");
  await targets.fill("");
  await page.getByRole("button", { name: "Save target roles" }).click();
  await page.getByText("Target roles saved.").waitFor();
  assert.deepEqual(savedTitles, []);
  console.log("Edge verified selecting, saving, reloading and clearing target roles.");
} finally {
  await browser.close();
}
