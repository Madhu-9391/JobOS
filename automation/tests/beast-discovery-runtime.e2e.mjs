
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { spawnSync } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';
import { registerE2eUser, api, runSql, baseUrl } from './e2e-support.mjs';
// Only run against the disposable fixture stack. The test creates synthetic records.
assert.equal(process.env.JOBOS_TEST_PROJECT, 'jobos-v52-qa');
assert.ok(process.env.JOBOS_TEST_COMPOSE_FILE);
assert.equal(process.env.JOBOS_PUBLIC_BASE_URL, 'http://127.0.0.1:28452');
assert.equal(baseUrl, 'http://localhost:25452');
const restart = process.env.JOBOS_TEST_RESTART_DISCOVERY === '1';
const user = await registerE2eUser('Discovery Regression', {uploadResume:false});
const req = (method,path,body) => api(user.page,user.token,method,path,body);
const paths = ['/api/discovery/sources', '/api/beast-mode/runs'];
const eligibleResumeText = 'Java Spring Boot PostgreSQL Git development. Six years professional experience.';
async function poll(get,predicate,timeoutMs=40000) {
  for (const until = Date.now()+timeoutMs; Date.now()<until;) {
    const result = await get();
    if (predicate(result)) return result;
    await sleep(400);
  }
  assert.fail('Timed out waiting for persisted workflow status');
}
function isolatedCompose(...args) {
  const result = spawnSync('docker', [
    'compose', '-f', process.env.JOBOS_TEST_COMPOSE_FILE, '-p', process.env.JOBOS_TEST_PROJECT, ...args,
  ], { encoding: 'utf8', timeout: 20000 });
  assert.equal(result.status, 0, result.stderr || result.error?.message);
  return result.stdout.trim();
}

function providerStartCount() {
  return Number(isolatedCompose('exec', '-T', 'apify-fixture', 'node', '-e',
    "fetch('http://localhost:3490/qa/starts').then(r => r.text()).then(console.log)"));
}

function controlFixture(action) {
  assert.ok(action === 'hold' || action === 'release');
  isolatedCompose('exec', '-T', 'apify-fixture', 'node', '-e',
    `fetch('http://localhost:3490/qa/${action}', { method: 'POST' })
      .then(r => { if (!r.ok) process.exitCode = 1; })`);
}

try {
  const uid = runSql("select id from users where email='"+user.email+"'");
  assert.match(uid,/^[a-f0-9-]{36}$/);
  assert.equal(runSql("select version from flyway_schema_history where success and version='53'"),'53');
  runSql("insert into resumes(user_id,type,raw_text,extracted_json) values ('"+uid+"','MASTER','"+eligibleResumeText+"','"+JSON.stringify({skills:['Java','Spring Boot','PostgreSQL','Git']})+"')");
  await req('PUT','/api/discovery/apify',{token:'apify_api_syntheticFixtureOnly'});
  const suffix = randomUUID().slice(0,8);
  for (const actorId of ['fixture~success','fixture~failing']) {
    const source = await req('POST', paths[0], {label:actorId+' '+suffix,portal:'OTHER',
      actorId,input:{jobTitles:['Java Developer']},intervalMinutes:60,maxItems:50,acknowledged:false});
    const prefix = paths[0]+'/'+source.id;
    await req('POST',prefix+'/preview');
    await poll(()=>req('GET',prefix+'/runs'),rs=>rs.some(r=>r.preview && r.status==='SUCCEEDED' && r.itemsValid>0));
    runSql("update discovery_sources set last_run_at=now()-interval '2 hours' where id='"+source.id+"'");
    await req('PATCH',prefix,{enabled:true});
  }
  // Use up the synthetic account's two daily queue slots so this exercise stays within
  // discovery and its restart path, even as contextual screening evolves.
  runSql("insert into beast_mode_runs(user_id,status,jobs_queued_for_tailoring,queued_at,finished_at) "
    + "values ('"+uid+"','COMPLETED',2,now(),now())");
  if (restart) controlFixture('hold');
  const page=user.page;
  await page.goto(baseUrl+'/beast-mode');
  const start=page.getByRole('button',{name:'Start Beast Mode'});
  const limits=page.getByRole('spinbutton');
  await limits.nth(0).fill('60');
  await limits.nth(1).fill('2');
  const response=page.waitForResponse(r=>r.url().endsWith('/api/beast-mode/run') && r.request().method()==='POST');
  await start.click();
  const http=await response;
  assert.equal(http.status(),200,await http.text());
  const run=await http.json();
  assert.equal(run.status,'DISCOVERING');
  assert.equal(run.jobsQueuedForTailoring,0);
  assert.equal(runSql("select cardinality(discovery_run_ids) from beast_mode_runs where id='"+run.id+"'"),'2');
  const duplicate=await req('POST','/api/beast-mode/run',{atsThreshold:60,maxApplicationsPerDay:2});
  assert.equal(duplicate.id,run.id);
  if (restart) {
    const actorIds = () => runSql(`select string_agg(d.apify_run_id, ',' order by d.apify_run_id)
      from discovery_runs d join beast_mode_runs b on d.id = any(b.discovery_run_ids)
      where b.id = '${run.id}' and d.apify_run_id is not null`);
    const started = await poll(actorIds, ids => ids.split(',').length === 2);
    assert.equal(runSql("select status from beast_mode_runs where id='"+run.id+"'"), 'DISCOVERING');
    const starts = providerStartCount();
    assert.ok(starts >= 4);
    isolatedCompose('kill', '-s', 'SIGKILL', 'core-api');
    isolatedCompose('start', 'core-api');
    await poll(async () => {
      try {
        return (await fetch(process.env.JOBOS_PUBLIC_BASE_URL + '/actuator/health',
          { signal: AbortSignal.timeout(3000) })).ok;
      } catch {
        return false;
      }
    }, Boolean, 300000);
    assert.equal(actorIds(), started);
    assert.equal(providerStartCount(), starts);
    controlFixture('release');
    console.log('The API restarted while Beast Mode was waiting on both recorded Apify IDs.');
  }
  const terminal = await poll(async()=>(await req('GET',paths[1])).find(r=>r.id===run.id),
    r=>r && r.status!=='DISCOVERING' && r.status!=='RUNNING', 75000);
  assert.equal(terminal.status,'FAILED');
  assert.equal(terminal.errors.length,1,JSON.stringify(terminal.errors));
  assert.equal(terminal.jobsQueuedForTailoring,0);
  assert.equal(runSql("select count(*) from jobs where owner_user_id='"+uid+"' and title='Junior Java Developer'"),'1');
  assert.equal(runSql("select count(*) from job_matches m join jobs j on j.id=m.job_id where m.user_id='"+uid+"' and j.title='Junior Java Developer' and m.ats_score >= 50"),'1');
  assert.equal(runSql("select count(*) from jobs where owner_user_id='"+uid+"' and title='Sales Manager'"),'0');
  assert.equal(runSql("select count(*) from discovery_runs where user_id='"+uid+"' and not preview"),'2');
  assert.equal(runSql("select count(*) from applications where user_id='"+uid+"'"),'0');
  await page.getByText('FAILED',{exact:true}).first().waitFor();
  console.log('Signed-in browser, two-source isolation, database migration, import, scoring, title filtering, repeat start, and accurate failure status verified.');
} finally {
  try {
    if (restart) controlFixture('release');
  } finally {
    await user.close();
  }
}
