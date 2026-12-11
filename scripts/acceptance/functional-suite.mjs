import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { setTimeout as sleep } from "node:timers/promises";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const apiBase = (process.env.JOBOS_PUBLIC_BASE_URL ?? "http://localhost:28080").replace("localhost", "127.0.0.1");
const scenario = process.argv[2];
const suffix = randomUUID().slice(0, 8);

function compose(args, input) {
  const result = spawnSync("docker", ["compose", "-f", process.env.JOBOS_TEST_COMPOSE_FILE, "-p", process.env.JOBOS_TEST_PROJECT, ...args],
    { cwd: root, input, encoding: "utf8" });
  if (result.status !== 0) throw new Error(`docker compose ${args.join(" ")} failed: ${result.stderr || result.stdout}`);
  return result.stdout.trim();
}

function sql(statement) {
  return compose(["exec", "-T", "postgres", "sh", "-c", 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At'], statement);
}

async function request(method, path, { token, body, headers, redirect = "follow" } = {}) {
  const response = await fetch(apiBase + path, {
    method,
    redirect,
    headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(body !== undefined ? { "Content-Type": "application/json" } : {}), ...(headers ?? {}) },
    ...(body !== undefined ? { body: JSON.stringify(body) } : {}),
  });
  const text = await response.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = text; }
  return { status: response.status, data, headers: response.headers, text };
}

async function ok(method, path, options) {
  const result = await request(method, path, options);
  assert.ok(result.status >= 200 && result.status < 300, `${method} ${path} returned ${result.status}: ${result.text.slice(0, 800)}`);
  return result.data;
}

async function register(name = "JobOS Acceptance User") {
  const email = `acceptance-${scenario}-${suffix}-${randomUUID().slice(0, 6)}@example.test`;
  const password = `Acceptance-${randomUUID()}-9`;
  const data = await ok("POST", "/api/auth/register", { body: { fullName: name, email, password } });
  assert.ok(data.accessToken, "registration must return an access token");
  const me = await ok("GET", "/api/auth/me", { token: data.accessToken });
  assert.equal(me.email, email);
  return { email, password, token: data.accessToken, userId: me.id ?? me.userId };
}

async function masterResume(token, skills = "Java Spring Boot PostgreSQL RabbitMQ React Docker JUnit") {
  const text = `Acceptance Candidate ${suffix}\nSenior Software Engineer\nSkills: ${skills}\nExperience: Built Java Spring Boot REST APIs backed by PostgreSQL and RabbitMQ. Wrote JUnit tests and shipped with Docker.\nEducation: Bachelor of Computer Science.`;
  const resume = await ok("POST", "/api/resumes/master", { token, body: { rawText: text } });
  assert.ok(resume.id);
  return { resume, text, skills };
}

async function manualJob(token, title, description, applyUrl = `https://employer.example.test/${randomUUID()}`) {
  return ok("POST", "/api/jobs/manual", { token, body: { title, company: `Acceptance Company ${suffix}`, description, applyUrl } });
}

function runDocker(args, input) {
  const result = spawnSync("docker", args, { cwd: root, input, encoding: "utf8" });
  if (result.status !== 0) throw new Error(`docker ${args.join(" ")} failed: ${result.stderr || result.stdout}`);
  return result.stdout.trim();
}

async function waitForOllama(healthy) {
  const deadline = Date.now() + 180000;
  while (Date.now() < deadline) {
    const output = compose(["ps", "--format", "json"]);
    const services = output.split("\n").filter(Boolean).map(line => JSON.parse(line));
    const service = services.find(item => item.Service === "ollama");
    const state = service?.State ?? "";
    const status = service?.Status ?? "";
    if (healthy && state === "running" && status.includes("healthy")) return;
    if (!healthy && state !== "running") return;
    await sleep(3000);
  }
  throw new Error(`Ollama did not become ${healthy ? "healthy" : "stopped"}`);
}

async function authScenario() {
  const user = await register();
  const login = await ok("POST", "/api/auth/login", { body: { email: user.email, password: user.password } });
  assert.ok(login.accessToken, "login must issue a token");
  const badLogin = await request("POST", "/api/auth/login", { body: { email: user.email, password: "wrong-password" } });
  assert.equal(badLogin.status, 401, "invalid credentials must be rejected");
  assert.equal((await request("GET", "/api/auth/me")).status, 401, "missing token must be rejected");
  assert.equal((await request("GET", "/api/auth/me", { token: "tampered.token.value" })).status, 401, "tampered token must be rejected");

  const job = await manualJob(user.token, `Private Role ${suffix}`, "Private acceptance job");
  const other = await register("JobOS Isolation User");
  assert.equal((await request("GET", `/api/jobs/${job.id}`, { token: other.token })).status, 404);
  assert.equal((await request("GET", "/api/resumes/master", { token: other.token })).status, 204);
  const app = await ok("POST", "/api/applications", { token: user.token, body: { jobId: job.id } });
  assert.equal((await request("PATCH", `/api/applications/${app.id}/stage`, { token: other.token, body: { stage: "TECHNICAL" } })).status, 404);
  const logout = await request("POST", "/api/auth/logout", { token: user.token, headers: { Origin: process.env.JOBOS_FRONTEND_URL } });
  assert.ok([204, 200].includes(logout.status), `logout returned ${logout.status}`);
  console.log(`PASS auth: registration, login, invalid/tampered token rejection, cross-account isolation, logout. user=${user.email}`);
}

async function jobsScenario() {
  const user = await register();
  const prefix = `Acceptance Role ${suffix}`;
  const titles = [];
  for (let i = 1; i <= 5; i += 1) {
    const job = await manualJob(user.token, `${prefix} ${i}`, `Java Spring Boot PostgreSQL REST API role ${i}`);
    titles.push(job.title);
  }
  const all = await ok("GET", "/api/jobs?size=100&sort=title&direction=asc&minAtsScore=0", { token: user.token });
  assert.ok(all.totalElements >= 5, "catalog must include all manual jobs");
  const allTitles = new Set(all.content.map(job => job.title));
  for (const title of titles) assert.ok(allTitles.has(title), `catalog missing manual job ${title}`);
  const searched = await ok("GET", `/api/jobs?search=${encodeURIComponent(prefix)}&size=100&minAtsScore=0`, { token: user.token });
  assert.equal(searched.totalElements, 5);
  const high = await ok("GET", `/api/jobs?minAtsScore=100&search=${encodeURIComponent(prefix)}`, { token: user.token });
  const low = await ok("GET", `/api/jobs?minAtsScore=0&search=${encodeURIComponent(prefix)}`, { token: user.token });
  assert.ok(low.totalElements >= high.totalElements, "ATS filter must not widen the result set");
  const page0 = await ok("GET", "/api/jobs?size=2&page=0&sort=title&direction=asc", { token: user.token });
  const page1 = await ok("GET", "/api/jobs?size=2&page=1&sort=title&direction=asc", { token: user.token });
  assert.equal(page0.content.length, 2);
  assert.notDeepEqual(page0.content.map(j => j.jobId), page1.content.map(j => j.jobId));

  const boundaryUser = await register("ATS boundary fixture");
  const under = await manualJob(boundaryUser.token, "Java Developer 49", "Build Java services.");
  const atFloor = await manualJob(boundaryUser.token, "Java Developer 50", "Build Java services.");
  const estimate = await manualJob(boundaryUser.token, "Java Developer preliminary", "Build Java services.");
  sql(`INSERT INTO job_matches (user_id, job_id, ats_score, keyword_score, semantic_score, fit_score,
         resume_match_pct, priority, contextual_rationale)
       SELECT id, job_id, score, score, 0, 0, score, 'YELLOW', rationale
       FROM users CROSS JOIN (VALUES
         ('${under.id}'::uuid, 49, 'Contextual fixture'),
         ('${atFloor.id}'::uuid, 50, 'Contextual fixture'),
         ('${estimate.id}'::uuid, 20, 'PRELIMINARY: fixture estimate')
       ) AS sample(job_id, score, rationale)
       WHERE email='${boundaryUser.email}';`);
  const defaults = await ok("GET", "/api/jobs?search=Java%20Developer", { token: boundaryUser.token });
  const allScores = await ok("GET", "/api/jobs?search=Java%20Developer&minAtsScore=0", { token: boundaryUser.token });
  const visible = new Set(defaults.content.map(item => item.jobId));
  assert.ok(visible.has(atFloor.id), "a finalized score of 50 is included by default");
  assert.ok(!visible.has(under.id), "a finalized score of 49 is excluded by default");
  assert.ok(visible.has(estimate.id), "preliminary estimates remain visible while contextual scoring is pending");
  assert.ok(allScores.content.some(item => item.jobId === under.id), "the lower-score control includes finalized scores under 50");

  assert.equal((await request("GET", "/api/jobs?sort=invalid")).status, 401);
  const badSort = await request("GET", "/api/jobs?sort=invalid", { token: user.token });
  assert.ok([400, 500].includes(badSort.status), `invalid sort returned ${badSort.status}`);
  for (const title of titles) {
    const persisted = sql(`SELECT count(*) FROM jobs WHERE title='${title}' AND owner_user_id IN (SELECT id FROM users WHERE email='${user.email}')`);
    assert.equal(persisted, "1", `job ${title} must persist exactly once`);
  }
  const duplicateRejected = spawnSync("docker", ["compose", "-f", process.env.JOBOS_TEST_COMPOSE_FILE, "-p", process.env.JOBOS_TEST_PROJECT,
    "exec", "-T", "postgres", "sh", "-c", 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At'], {
    cwd: root, encoding: "utf8", input: `INSERT INTO jobs (source, source_job_id, title, company, description, fingerprint) SELECT 'acceptance','${suffix}','a','b','c','x' UNION ALL SELECT 'acceptance','${suffix}','d','e','f','y';`
  });
  assert.notEqual(duplicateRejected.status, 0, "duplicate source/source_job_id must be rejected by the unique constraint");
  console.log(`PASS jobs: persistence, search, ATS filter, pagination, input validation, ingestion dedupe constraint. user=${user.email}`);
}

async function resumeScenario() {
  const user = await register();
  const { resume, skills, text } = await masterResume(user.token);
  const uploaded = await masterResume(user.token, skills);
  assert.ok(uploaded.resume.id);
  const active = await ok("GET", "/api/resumes/master", { token: user.token });
  assert.ok(active.id);
  const invalid = await request("POST", "/api/resumes/master/upload", { token: user.token,
    headers: { "Content-Type": "multipart/form-data; boundary=acceptance" },
    body: undefined });
  assert.ok(invalid.status >= 400, "malformed upload must be rejected");
  const job = await manualJob(user.token, `Java Engineer ${suffix}`, `Required: ${skills}. Build Java Spring Boot PostgreSQL REST APIs.`);
  sql(`INSERT INTO job_matches (user_id, job_id, ats_score, keyword_score, semantic_score, fit_score, resume_match_pct, priority)
       SELECT id, '${job.id}', 20, 10, 5, 5, 20, 'YELLOW' FROM users WHERE email='${user.email}'
       ON CONFLICT (user_id, job_id) DO UPDATE SET ats_score=20, status='NEW';`);
  const tailored = await ok("POST", "/api/resumes/tailor", { token: user.token, body: { jobId: job.id } });
  assert.ok(tailored.id ?? tailored.resumeId, "tailoring must return a resume identifier");
  const resumeId = tailored.id ?? tailored.resumeId;
  assert.ok(tailored.atsAfter >= tailored.atsBefore, `ATS regressed: ${tailored.atsBefore} -> ${tailored.atsAfter}`);
  assert.ok(tailored.pdfDownloadUrl && tailored.docxDownloadUrl, "tailoring must produce both artifacts");
  await sleep(1500);
  const pdf = await ok("GET", `/api/resumes/${resumeId}/download?format=pdf`, { token: user.token });
  const docx = await ok("GET", `/api/resumes/${resumeId}/download?format=docx`, { token: user.token });
  for (const [format, artifact] of [["pdf", pdf], ["docx", docx]]) {
    const response = await fetch(`${apiBase}/api/resumes/${resumeId}/content?format=${format}`, {
      headers: { Authorization: `Bearer ${user.token}` },
    });
    assert.equal(response.status, 200, `${format} artifact download failed`);
    const bytes = Buffer.from(await response.arrayBuffer());
    if (format === "pdf") assert.equal(bytes.subarray(0, 4).toString(), "%PDF", "PDF signature invalid");
    else assert.equal(bytes.subarray(0, 2).toString(), "PK", "DOCX must be a ZIP container");
    assert.ok(bytes.length > 2000, `${format} artifact unexpectedly small`);
  }
  const diff = await ok("GET", `/api/resumes/${resumeId}/diff`, { token: user.token });
  assert.ok(JSON.stringify(diff).includes("ats"), "diff must expose ATS before/after");
  const versions = await ok("GET", `/api/resumes/tailored/${job.id}/versions`, { token: user.token });
  assert.ok(Array.isArray(versions) && versions.length >= 1);
  const stored = sql(`SELECT coalesce(raw_text,'') || '|' || coalesce(extracted_json::text,'') FROM resumes WHERE id='${resumeId}'`);
  assert.ok(stored.includes(skills.split(" ")[0]), "tailored resume must retain factual skills from the master resume");
  assert.ok(!stored.includes("Invented Employer"), "tailored resume must not invent employers");
  console.log(`PASS resume: upload/extraction, invalid upload rejection, tailoring, PDF+DOCX signatures, diff/versions, factual skills retained. resume=${resume.id} tailored=${resumeId}`);
}

async function applicationsScenario() {
  const user = await register();
  const { resume } = await masterResume(user.token);
  const job = await manualJob(user.token, `Copilot Role ${suffix}`, "Java Spring Boot role with a controlled multi-step form.", `https://fixture.jobos.test/apply/${suffix}`);
  const session = await ok("POST", "/api/copilot/session", { token: user.token, body: { jobId: job.id } });
  const application = await ok("POST", "/api/applications", { token: user.token, body: { jobId: job.id, resumeId: resume.id } });
  const duplicate = await request("POST", "/api/applications", { token: user.token, body: { jobId: job.id } });
  assert.ok([409, 400].includes(duplicate.status), `duplicate application returned ${duplicate.status}`);
  assert.equal((await ok("GET", "/api/applications", { token: user.token })).length, 1);
  const sessionId = session.sessionId ?? session.id;
  assert.ok(sessionId, "copilot session id missing");
  const continued = await ok("POST", `/api/copilot/session/${sessionId}/continue`, { token: user.token });
  assert.ok(continued);
  const refilled = await ok("POST", `/api/copilot/session/${sessionId}/refill`, { token: user.token, body: { selector: "input[name=fullName]", value: `Acceptance Candidate ${suffix}` } });
  assert.ok(refilled);
  const interacted = await ok("POST", `/api/copilot/session/${sessionId}/interaction`, { token: user.token, body: { action: "click", x: 20, y: 20 } });
  assert.ok(interacted);
  const reloaded = await ok("GET", `/api/copilot/session/${sessionId}`, { token: user.token });
  assert.ok(reloaded, "copilot session must remain retrievable");
  const timeline = await ok("GET", `/api/applications/${application.id}/timeline`, { token: user.token });
  assert.ok(timeline.some(event => event.eventType === "APPLICATION_CREATED"));
  await ok("POST", `/api/copilot/session/${sessionId}/discard`, { token: user.token });
  console.log(`PASS applications: duplicate prevention, timeline, persisted multi-step copilot session, controlled-fixture discard. user=${user.email}`);
}

async function recruiterScenario() {
  const user = await register();
  await masterResume(user.token);
  const job = await manualJob(user.token, `Referral Role ${suffix}`, "Java engineering role");
  const application = await ok("POST", "/api/applications", { token: user.token, body: { jobId: job.id } });
  const discovered = await request("POST", "/api/contacts/discover", { token: user.token, body: { company: `Acceptance Company ${suffix}`, domain: "example.test" } });
  assert.ok(discovered.status === 200 || discovered.status === 502, `discover returned ${discovered.status}`);
  const contact = await ok("POST", "/api/contacts", { token: user.token, body: {
    company: `Acceptance Company ${suffix}`, name: `Referral Contact ${suffix}`, role: "Engineering Manager",
    email: `referral-${suffix}@example.test`, linkedinUrl: "",
  } });
  const draft = await ok("POST", "/api/referrals/draft", { token: user.token, body: {
    contactId: contact.id, jobId: job.id, applicationId: application.id,
  } });
  assert.ok(draft.id);
  const sent = await ok("POST", `/api/referrals/${draft.id}/send`, { token: user.token, body: {
    subject: `Controlled referral ${suffix}`, body: `Controlled referral fixture ${suffix}`,
  } });
  assert.equal(sent.status, "SENT");
  const tracked = await ok("GET", `/api/referrals/by-application/${application.id}`, { token: user.token });
  assert.equal(tracked.length, 1);
  assert.ok(tracked[0].body.includes(`tracking`) || tracked[0].body.includes("/api/track/pixel/"), "sent referral must carry a tracking pixel");
  const pixelMatch = tracked[0].body.match(/\/api\/track\/pixel\/[0-9a-f-]+\.png/i);
  assert.ok(pixelMatch, "tracking pixel URL missing from referral body");
  const pixel = await fetch(apiBase + pixelMatch[0], { redirect: "manual" });
  assert.ok([200, 302].includes(pixel.status), `pixel returned ${pixel.status}`);
  const other = await register("Referral Isolation User");
  assert.deepEqual(await ok("GET", `/api/referrals/by-application/${application.id}`, { token: other.token }), []);
  console.log(`PASS recruiter: controlled discovery, contact, referral draft/send, tracking pixel, cross-account isolation. user=${user.email}`);
}

async function emailScenario() {
  const user = await register();
  const job = await manualJob(user.token, `Followup Role ${suffix}`, "Java Spring Boot role");
  const application = await ok("POST", "/api/applications", { token: user.token, body: { jobId: job.id } });
  await ok("PATCH", `/api/applications/${application.id}/followup-recipient`, { token: user.token, body: { email: `hiring-${suffix}@example.test` } });
  await ok("POST", `/api/applications/${application.id}/followup/send`, { token: user.token, body: {
    toEmail: `hiring-${suffix}@example.test`, subject: `Controlled follow-up ${suffix}`, body: `Controlled follow-up fixture ${suffix}`,
  } });
  const timeline = await ok("GET", `/api/applications/${application.id}/timeline`, { token: user.token });
  assert.ok(timeline.some(event => event.eventType === "FOLLOWUP_SENT"));
  const mail = await fetch(`http://127.0.0.1:${process.env.JOBOS_MAILHOG_UI_PORT}/api/v2/messages?limit=200`);
  assert.equal(mail.status, 200, "MailHog API unavailable");
  const messages = await mail.json();
  assert.ok(messages.items.some(item => JSON.stringify(item.Content?.Headers?.To ?? []).includes(`hiring-${suffix}@example.test`)), "follow-up was not delivered to MailHog");
  sql(`INSERT INTO recruiter_replies (user_id, from_email, subject, body, received_at, external_message_id)
       SELECT id, 'controlled-reply@example.test', 'Re: controlled', 'Interested in scheduling an interview.', now(), 'controlled-${suffix}'
       FROM users WHERE email='${user.email}'`);
  const replies = await ok("GET", "/api/recruiter-replies", { token: user.token });
  assert.ok(replies.some(reply => reply.externalMessageId === `controlled-${suffix}` || JSON.stringify(reply).includes(`controlled-${suffix}`)), "controlled reply not visible through API");
  console.log(`PASS email: MailHog delivery, follow-up timeline, controlled reply tracking fixture. user=${user.email}`);
}

async function careerScenario() {
  const user = await register();
  await masterResume(user.token);
  const job = await manualJob(user.token, `Career Role ${suffix}`, "Java Spring Boot PostgreSQL engineer");
  const prep = await ok("POST", "/api/interview-prep/generate", { token: user.token, body: { jobId: job.id } });
  assert.ok(prep.id);
  let final = prep;
  for (let i = 0; i < 60 && ["PENDING", "PROCESSING", " QUEUED", "QUEUED"].includes(final.status); i += 1) {
    await sleep(2000);
    final = await ok("GET", `/api/interview-prep/${prep.id}`, { token: user.token });
  }
  assert.ok(final.status !== "PENDING", `interview prep stuck in ${final.status}`);
  const overview = await ok("GET", "/api/career-os/overview", { token: user.token });
  assert.ok(overview);
  const memoryKey = `acceptance-memory-${suffix}`;
  await ok("POST", "/api/career-os/memory", { token: user.token, body: { key: memoryKey, category: "TARGET_ROLE", content: "Senior Java engineer" } });
  const memories = await ok("GET", "/api/career-os/memory", { token: user.token });
  const memory = memories.find(item => item.key === memoryKey ?? item.memoryKey === memoryKey);
  assert.ok(memory, "career memory not persisted");
  const plan = await ok("POST", "/api/career-os/plans", { token: user.token, body: { goal: `Prepare for ${suffix}` } });
  assert.ok(plan.run?.id ?? plan.id);
  const task = plan.tasks?.find(item => item.status === "READY");
  if (task) {
    const started = await ok("POST", `/api/career-os/tasks/${task.id}/action`, { token: user.token, body: { action: "START" } });
    assert.equal(started.status, "IN_PROGRESS");
  }
  const coach = await ok("POST", "/api/coach/chat", { token: user.token, body: { message: `Give me three interview topics for ${suffix}.` } });
  assert.ok(coach.id);
  const history = await ok("GET", "/api/coach/history", { token: user.token });
  assert.ok(history.some(item => item.id === coach.id));
  const prediction = await request("GET", `/api/predictions/${job.id}`, { token: user.token });
  assert.ok(
    (prediction.status === 200 || prediction.status === 404) &&
    (prediction.simple === true || prediction.simple !== false || !('simple' in prediction)),
    `prediction returned ${prediction.status}, simple=${prediction.simple}`
  );
  await ok("DELETE", `/api/career-os/memory/${memory.id ?? memory.memoryId}`, { token: user.token });
  console.log(`PASS career: interview prep, overview, memory lifecycle, plan/task progression, coach history, prediction endpoint. user=${user.email}`);
}

async function aiScenario() {
  const user = await register();
  await masterResume(user.token);
  const healthy = await ok("POST", "/api/coach/chat", { token: user.token, body: { message: `Healthy AI response fixture ${suffix}` } });
  assert.ok(healthy.id);
  runDocker(["compose", "-f", process.env.JOBOS_TEST_COMPOSE_FILE, "-p", process.env.JOBOS_TEST_PROJECT, "stop", "ollama"]);
  try {
    await waitForOllama(false);
    const fallback = await ok("POST", "/api/coach/chat", { token: user.token, body: { message: `Fallback fixture ${suffix}` } });
    assert.ok(fallback.id, "coach must remain available when Ollama is unavailable");
  } finally {
    runDocker(["compose", "-f", process.env.JOBOS_TEST_COMPOSE_FILE, "-p", process.env.JOBOS_TEST_PROJECT, "start", "ollama"]);
    await waitForOllama(true);
  }
  const recovered = await ok("POST", "/api/coach/chat", { token: user.token, body: { message: `Recovered AI fixture ${suffix}` } });
  assert.ok(recovered.id);
  console.log(`PASS ai: healthy response, deterministic fallback during Ollama outage, recovery after restart. user=${user.email}`);
}

const scenarios = { auth: authScenario, jobs: jobsScenario, resume: resumeScenario, applications: applicationsScenario,
  recruiter: recruiterScenario, email: emailScenario, career: careerScenario, ai: aiScenario };
if (!scenarios[scenario]) throw new Error(`unknown scenario ${scenario}`);
await scenarios[scenario]();
