import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { api, baseUrl, registerE2eUser, runSql } from "./e2e-support.mjs";

const user = await registerE2eUser("JobOS Module E2E User", { uploadResume: false });
const suffix = randomUUID().slice(0, 8);

try {
  const resumeText = [
    "Jordan Example",
    "Senior Java developer with 8 years of Spring Boot, PostgreSQL, RabbitMQ and React experience.",
    "Built distributed job discovery and application workflows.",
  ].join("\n");
  const resume = await api(user.page, user.token, "POST", "/api/resumes/master", { rawText: resumeText });
  assert.ok(resume.id);
  assert.equal(resume.type, "MASTER");
  assert.equal((await api(user.page, user.token, "GET", "/api/resumes/master")).id, resume.id);

  const contact = await api(user.page, user.token, "POST", "/api/contacts", {
    company: `E2E Company ${suffix}`,
    name: `Candidate Contact ${suffix}`,
    role: "Engineering Manager",
    email: `contact-${suffix}@example.test`,
  });
  assert.ok(contact.id);
  // Seed a referral history row to prove archiving retains relational history.
  runSql(`INSERT INTO referral_emails (contact_id, subject, body) VALUES ('${contact.id}', 'E2E referral history', 'Retained after archive');`);
  const contacts = await api(user.page, user.token, "GET", "/api/contacts");
  assert.ok(contacts.some((item) => item.id === contact.id));

  const memoryKey = `target-role-${suffix}`;
  await api(user.page, user.token, "POST", "/api/career-os/memory", {
    key: memoryKey,
    category: "TARGET_ROLE",
    content: "Senior Java platform engineer",
  });
  const memories = await api(user.page, user.token, "GET", "/api/career-os/memory");
  assert.ok(memories.some((item) => item.key === memoryKey));

  const plan = await api(user.page, user.token, "POST", "/api/career-os/plans", {
    goal: "Prepare for senior Java platform interviews",
  });
  assert.ok(plan.run.id);
  assert.equal(plan.run.status, "ACTIVE");
  assert.ok(plan.tasks.length > 0, "career plan should contain actionable tasks");
  const manualTask = plan.tasks.find((task) => task.status === "READY");
  assert.ok(manualTask, "career plan should contain a task ready for user action");
  const progressTask = await api(user.page, user.token, "POST", `/api/career-os/tasks/${manualTask.id}/action`, { action: "START" });
  assert.equal(progressTask.status, "IN_PROGRESS", "manual work must have a distinct state from AI execution");
  const persistedTaskState = runSql(`SELECT status FROM career_agent_tasks WHERE id='${manualTask.id}' AND user_id IN (SELECT id FROM users WHERE email='${user.email}');`);
  assert.equal(persistedTaskState, "IN_PROGRESS", "manual progress must persist in PostgreSQL");
  const completedTask = await api(user.page, user.token, "POST", `/api/career-os/tasks/${manualTask.id}/action`, { action: "COMPLETE" });
  assert.equal(completedTask.status, "COMPLETED");

  const coachReply = await api(user.page, user.token, "POST", "/api/coach/chat", {
    message: "How should I prepare for a senior Java interview?",
  });
  assert.ok(coachReply.id);
  const history = await api(user.page, user.token, "GET", "/api/coach/history");
  assert.ok(history.some((item) => item.id === coachReply.id));

  const beastMode = await api(user.page, user.token, "POST", "/api/beast-mode/run");
  assert.ok(beastMode.id);
  assert.equal(typeof beastMode.status, "string");

  const notificationCount = await api(user.page, user.token, "GET", "/api/notifications/unread-count");
  assert.equal(typeof notificationCount.count, "number");
  const notifications = await api(user.page, user.token, "GET", "/api/notifications");
  const beastModeNotice = notifications.find((item) => item.type === "BEAST_MODE_COMPLETE");
  assert.ok(beastModeNotice, "the completed Beast Mode run should create a persisted notification");
  await api(user.page, user.token, "POST", `/api/notifications/${beastModeNotice.id}/read`);
  const notificationsAfterRead = await api(user.page, user.token, "GET", "/api/notifications");
  assert.equal(notificationsAfterRead.find((item) => item.id === beastModeNotice.id)?.isRead, true,
    "notification read state should persist after the API mutation");

  await user.page.goto(`${baseUrl}/resume`);
  await user.page.getByRole("heading", { name: "Master resume" }).waitFor();
  await user.page.reload();
  await user.page.getByText("Current master resume", { exact: false }).waitFor();
  assert.equal((await api(user.page, user.token, "GET", "/api/resumes/master")).id, resume.id);

  await user.page.goto(`${baseUrl}/contacts`);
  await user.page.getByRole("heading", { name: "Contacts" }).waitFor();
  await user.page.getByText(`Candidate Contact ${suffix}`, { exact: false }).waitFor();

  // Contact CRM lifecycle: edit then archive without hard-deleting referral history.
  const contactCard = user.page.locator("div.rounded-lg.border.bg-ink-900").filter({
    hasText: `Candidate Contact ${suffix}`,
  }).last();
  await contactCard.getByRole("button", { name: "Edit" }).click();
  await user.page.getByRole("textbox", { name: "Name", exact: true }).fill(`Updated Contact ${suffix}`);
  await user.page.getByRole("button", { name: "Save changes" }).click();
  await user.page.getByText(`Updated Contact ${suffix}`, { exact: false }).waitFor();
  const updatedContactCard = user.page.locator("div.rounded-lg.border.bg-ink-900").filter({
    hasText: `Updated Contact ${suffix}`,
  }).last();
  const archiveDialogPromise = user.page.waitForEvent("dialog").then((dialog) => dialog.accept());
  await updatedContactCard.getByRole("button", { name: "Archive" }).click();
  await archiveDialogPromise;
  await user.page.getByText("No contacts yet.", { exact: false }).waitFor();
  const activeAfterArchive = await api(user.page, user.token, "GET", "/api/contacts");
  assert.ok(!activeAfterArchive.some((item) => item.id === contact.id));

  await user.page.goto(`${baseUrl}/coach`);
  await user.page.getByRole("heading", { name: "Career Coach" }).waitFor();
  await user.page.getByText("How should I prepare for a senior Java interview?", { exact: false }).waitFor();

  await user.page.goto(`${baseUrl}/career-os`);
  await user.page.getByRole("heading", { name: "Career Command Center" }).waitFor();
  await user.page.getByText(memoryKey, { exact: false }).waitFor();

  await user.page.goto(`${baseUrl}/beast-mode`);
  await user.page.getByRole("heading", { name: "Beast Mode" }).waitFor();

  const persisted = runSql(`
    SELECT
      (SELECT count(*) FROM resumes r JOIN users u ON u.id=r.user_id WHERE u.email='${user.email}' AND r.type='MASTER')::text || '|' ||
      (SELECT count(*) FROM contacts c JOIN users u ON u.id=c.user_id WHERE u.email='${user.email}' AND c.company LIKE 'E2E Company ${suffix}')::text || '|' ||
      (SELECT count(*) FROM contacts c JOIN users u ON u.id=c.user_id WHERE u.email='${user.email}' AND c.company LIKE 'E2E Company ${suffix}' AND c.is_active=FALSE)::text || '|' ||
      (SELECT count(*) FROM referral_emails re JOIN contacts c ON c.id=re.contact_id JOIN users u ON u.id=c.user_id WHERE u.email='${user.email}' AND c.company LIKE 'E2E Company ${suffix}')::text || '|' ||
      (SELECT count(*) FROM career_memory m JOIN users u ON u.id=m.user_id WHERE u.email='${user.email}' AND m.memory_key='${memoryKey}')::text || '|' ||
      (SELECT count(*) FROM chat_messages cm JOIN users u ON u.id=cm.user_id WHERE u.email='${user.email}')::text || '|' ||
      (SELECT count(*) FROM beast_mode_runs bm JOIN users u ON u.id=bm.user_id WHERE u.email='${user.email}')::text;
  `);
  assert.equal(persisted.split("|")[0], "1");
  assert.equal(persisted.split("|")[1], "1");
  assert.equal(persisted.split("|")[2], "1", "archived contact should remain stored");
  assert.equal(persisted.split("|")[3], "1", "archived contact must retain referral history");
  assert.ok(Number(persisted.split("|")[4]) >= 1);
  assert.ok(Number(persisted.split("|")[5]) >= 1);
  assert.equal(persisted.split("|")[6], "1");

  console.log("PASS: resume, contact create/edit/archive, Career OS memory/plan, Coach history, Beast Mode status and notification API; browser UI and PostgreSQL persistence verified.");
} finally {
  await user.close();
}
