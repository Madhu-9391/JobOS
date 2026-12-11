import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';
import { registerE2eUser, api, baseUrl, runSql } from './e2e-support.mjs';

assert.equal(process.env.JOBOS_TEST_PROJECT, 'jobos-v52-qa');
assert.equal(process.env.JOBOS_PUBLIC_BASE_URL, 'http://127.0.0.1:28452');
assert.equal(baseUrl, 'http://localhost:25452');
assert.ok(process.env.JOBOS_TEST_COMPOSE_FILE);

async function poll(get, condition) {
  const until = Date.now() + 65000;
  while (Date.now() < until) {
    const value = await get();
    if (condition(value)) return value;
    await sleep(500);
  }
  assert.fail('Company watch did not reach the expected state');
}

function feed(state) {
  const result = spawnSync('docker', ['compose', '-f', process.env.JOBOS_TEST_COMPOSE_FILE, '-p',
    process.env.JOBOS_TEST_PROJECT, 'exec', '-T', 'company-fixture', 'node', '-e',
    `fetch('http://localhost:3492/fixture/${state}',{method:'POST'})
      .then(r=>{if(!r.ok) process.exitCode=1;})`], {encoding:'utf8',timeout:25000});
  assert.equal(result.status, 0, result.stderr);
}

const user = await registerE2eUser('Company Watch QA', {uploadResume:false});
const req = (method, path, body) => api(user.page, user.token, method, path, body);
const watches = '/api/company-watches';
try {
  feed('initial');
  const page = user.page;
  await page.goto(baseUrl+'/discovery');
  await page.getByLabel('Company name').fill('QA Greenhouse');
  await page.getByLabel('Careers page URL').fill('https://job-boards.greenhouse.io/demo');
  await page.getByRole('button',{name:'Follow company'}).click();
  await page.getByRole('heading',{name:'QA Greenhouse'}).waitFor();
  const watched = await poll(() => req('GET',watches), list => list.find(watch => watch.lastVerifiedAt));
  const watch = watched.find(item => item.company === 'QA Greenhouse');
  assert.equal(watch.provider, 'greenhouse');

  const jobSql = `from jobs where company_watch_id='${watch.id}'`;
  const first = runSql(`select id ${jobSql}`);
  assert.match(first,/^[0-9a-f-]{36}$/);
  const catalog = () => req('GET','/api/jobs?search=QA%20Greenhouse');
  assert.equal((await catalog()).content[0].title,'Java Developer');

  const due = () => runSql(`update company_watches set next_sync_at=now(), last_attempt_at=null where id='${watch.id}'`);
  feed('updated');
  due();
  await poll(catalog, jobs => jobs.content[0]?.title === 'Java Developer II');

  feed('outage');
  due();
  await poll(() => req('GET',watches), list => list.some(item => item.lastError));
  assert.equal(runSql(`select count(*) ${jobSql} and closed_at is null`),'1');

  feed('closed');
  due();
  await poll(catalog, jobs => jobs.content.length === 0);
  assert.equal(runSql(`select count(*) ${jobSql} and closed_at is not null`),'1');

  feed('updated');
  due();
  await poll(catalog, jobs => jobs.content[0]?.title === 'Java Developer II');
  assert.equal(runSql(`select id ${jobSql} and closed_at is null`), first);

  for (const [provider, board] of [['lever','https://jobs.lever.co/demo'], ['ashby','https://jobs.ashbyhq.com/Demo']]) {
    const record = await req('POST',watches,{ company:'QA '+provider,careerUrl:board,intervalMinutes:60 });
    await poll(() => req('GET',watches), list => list.find(item => item.id === record.id && item.lastVerifiedAt));
    assert.equal(runSql(`select count(*) from jobs where company_watch_id='${record.id}'`),'1');
  }
  const outsider = await registerE2eUser('Company Watch Isolation QA', {uploadResume:false});
  try {
    assert.deepEqual(await api(outsider.page,outsider.token,'GET',watches),[]);
    const otherJobs = await api(outsider.page,outsider.token,'GET','/api/jobs?search=QA%20Greenhouse');
    assert.equal(otherJobs.content.length,0);
  } finally { await outsider.close(); }

  await page.getByRole('article').filter({hasText:'QA Greenhouse'}).getByRole('button',{name:'Pause'}).click();
  await poll(() => req('GET',watches), list => list.some(item => item.id === watch.id && !item.enabled));
  console.log('Company watchlist, all three official adapters, update, outage, closure, reopening and account isolation verified.');
} finally { await user.close(); }
