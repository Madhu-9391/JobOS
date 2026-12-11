import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { setTimeout as sleep } from 'node:timers/promises';
import { api, baseUrl, registerE2eUser, runSql } from './e2e-support.mjs';

// Disposable stack only. Seed a candidate score to isolate the real queue-to-packet
// pipeline. Real AI/compilation are required; no external employer submission is made.
const user = await registerE2eUser('JobOS Beast Preparation E2E', { uploadResume: false });
try {
  const suffix = randomUUID().slice(0, 8);
  const title = `Java Developer ${suffix}`;
  const company = `Beast Fixture ${suffix}`;
  const skills = 'Java, Spring Boot, REST API, SQL, PostgreSQL, Git, Docker, JUnit, Maven, AWS, Kafka, CI/CD, Microservices';
  await api(user.page, user.token, 'POST', '/api/resumes/master', {rawText: `JobOS Beast Preparation E2E\nSenior Software Developer\nSkills: ${skills}\nExperience: 6 years developing Java Spring Boot REST API services backed by PostgreSQL. Built AWS and Kafka integrations, used CI/CD and microservices, wrote SQL queries and JUnit tests, and used Git, Docker and Maven.\nEducation: Bachelor of Computer Science.`});
  await api(user.page, user.token, 'POST', '/api/jobs/manual', {title, company, description: 'Required skills: Java, Spring Boot, REST API, SQL, PostgreSQL. Preferred skills: AWS, Kafka, CI/CD, Microservices. 3+ years of experience. Bachelor degree required.', applyUrl: `https://example.test/${suffix}`});
  const catalog = await api(user.page, user.token, 'GET', `/api/jobs?search=${encodeURIComponent(title)}`);
  const jobId = catalog.content.find(j => j.title === title)?.jobId;
  assert.match(jobId ?? '', /^[0-9a-f-]{36}$/i);
  await api(user.page, user.token, 'PUT', '/api/jobs/target-titles', {titles:[title]});
  runSql(`INSERT INTO job_matches(user_id,job_id,ats_score,keyword_score,semantic_score,fit_score,resume_match_pct,priority)
    SELECT id,'${jobId}',85,55,20,10,85,'GREEN' FROM users WHERE email='${user.email}'
    ON CONFLICT(user_id,job_id) DO UPDATE SET ats_score=85,status='NEW';`);
  const run = await api(user.page, user.token, 'POST', '/api/beast-mode/run');
  assert.equal(run.jobsQueuedForTailoring, 1, 'must process a real queued item, not an empty run');
  let terminal;
  const deadline = Date.now() + 20 * 60_000;
  while (Date.now() < deadline) {
    terminal = (await api(user.page,user.token,'GET','/api/beast-mode/runs')).find(r => r.id === run.id);
    if (terminal && terminal.status !== 'RUNNING') break;
    await sleep(3000);
  }
  assert.equal(terminal?.status,'COMPLETED', JSON.stringify(terminal));
  assert.equal(terminal.applicationsCreated,1);
  assert.equal(terminal.applicationsSubmitted,0,'fixture must never submit externally');
  assert.deepEqual(terminal.errors,[]);
  assert.equal(runSql(`SELECT count(*) FROM applications a JOIN users u ON u.id=a.user_id JOIN cover_letters c ON c.application_id=a.id JOIN resumes r ON r.id=a.resume_id AND r.user_id=u.id AND r.job_id=a.job_id AND r.type='TAILORED' WHERE u.email='${user.email}' AND a.job_id='${jobId}' AND a.stage='PREPARED' AND c.status='COMPLETE' AND c.pdf_object_key IS NOT NULL AND r.pdf_object_key IS NOT NULL AND r.ats_score>=85;`),'1');
  const events = await api(user.page,user.token,'GET',`/api/beast-mode/runs/${run.id}/events`);
  for (const stage of ['CLAIMED','ATS_VALIDATED','PROTECTED_EXECUTION','APPLICATION_PREPARED','DOCUMENTS_READY','APPLICATION_OUTCOME_PREPARED','OUTREACH_EVALUATED']) {
    assert.ok(events.some(event => event.jobId === jobId && event.stage === stage), `missing milestone ${stage}`);
  }
  const outsider = await registerE2eUser('JobOS Workflow History Isolation');
  try {
    assert.deepEqual(await api(outsider.page,outsider.token,'GET',`/api/beast-mode/runs/${run.id}/events`),[]);
  } finally { await outsider.close(); }
  await user.page.goto(`${baseUrl}/applications`);
  await user.page.getByText(title,{exact:true}).waitFor();
  await user.page.reload();
  await user.page.getByText(title,{exact:true}).waitFor();
  console.log('PASS: nonempty Beast Mode queue, actual tailoring/cover generation, database packet persistence and UI refresh (no external submission).');
} finally { await user.close(); }
