import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { registerE2eUser, api, baseUrl, runSql } from './e2e-support.mjs';

assert.equal(process.env.JOBOS_TEST_PROJECT, 'jobos-v52-qa');
assert.equal(process.env.JOBOS_PUBLIC_BASE_URL, 'http://127.0.0.1:28452');
assert.equal(baseUrl, 'http://localhost:25452');
assert.ok(process.env.JOBOS_TEST_COMPOSE_FILE);
const user = await registerE2eUser('ATS Assessment Regression', { uploadResume: false });
const req = (method, path, body) => api(user.page, user.token, method, path, body);

async function poll(get, condition, timeout = 60000) {
  const end = Date.now() + timeout;
  while (Date.now() < end) {
    const result = await get();
    if (condition(result)) return result;
    await sleep(500);
  }
  assert.fail('Timed out waiting for the contextual ATS regression.');
}

try {
  const uid = runSql("select id from users where email='" + user.email + "'");
  assert.match(uid, /^[a-f0-9-]{36}$/);
  runSql(`insert into resumes(user_id,type,raw_text,extracted_json) values
    ('${uid}','MASTER','Java Spring Boot PostgreSQL Git development.',
     '{"skills":["Java","Spring Boot","PostgreSQL","Git"]}')`);
  await req('PUT', '/api/jobs/target-titles', { titles: ['Java Developer'] });
  const job = await req('POST', '/api/jobs/manual', {
    title: 'Junior Java Developer', company: 'Contextual QA Employer',
    description: 'Build Java and Spring Boot services with PostgreSQL and Git.',
    applyUrl: 'https://example.com/contextual-fixture',
  });
  assert.match(job.id, /^[a-f0-9-]{36}$/);
  await poll(() => runSql(`select ats_score from job_matches where user_id='${uid}'
    and job_id='${job.id}' and contextual_rationale like 'PRELIMINARY:%'`), score => score === '60');
  const run = await req('POST', '/api/beast-mode/run', { atsThreshold: 75, maxApplicationsPerDay: 1 });
  assert.equal(run.jobsQueuedForTailoring, 1);
  const terminal = await poll(async () => {
    return (await req('GET', '/api/beast-mode/runs')).find(item => item.id === run.id);
  }, item => item && item.status !== 'RUNNING');
  assert.equal(terminal.status, 'COMPLETED', JSON.stringify(terminal));
  assert.equal(terminal.applicationsCreated, 0);
  const assessment = runSql(`select ats_score, contextual_rationale from job_matches
    where user_id='${uid}' and job_id='${job.id}'`);
  assert.match(assessment, /^\d+\|Fixture assessment found limited evidence/);
  assert.ok(Number(assessment.split('|')[0]) < 50);
  const events = await req('GET', `/api/beast-mode/runs/${run.id}/events`);
  assert.ok(events.some(event => event.stage === 'CONTEXTUAL_ATS_SCORED'));
  assert.ok(!events.some(event => event.stage === 'ATS_VALIDATED' || event.stage === 'BROWSER_DISPATCH'));
  await user.page.goto(baseUrl + '/beast-mode');
  await user.page.getByText('COMPLETED', { exact: true }).first().waitFor();
  console.log('Beast Mode contextually scored the preliminary match and excluded the low final score before tailoring.');
} finally {
  await user.close();
}
