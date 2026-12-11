import http from 'node:http';
const runs = new Map();
let num = 0;
let holdImports = false;
http.createServer((req, res) => {
  const path = new URL(req.url, 'http://localhost').pathname;
  const send = (status, body) => {
    res.writeHead(status, {'Content-Type':'application/json'});
    res.end(JSON.stringify(body));
  };
  if (path === '/qa/hold' && req.method === 'POST') {
    holdImports = true;
    return send(200, { held: true });
  }
  if (path === '/qa/release' && req.method === 'POST') {
    holdImports = false;
    return send(200, { held: false });
  }
  if (path === '/qa/starts') return send(200, num);
  if (path === '/v2/users/me') return send(200,{data:{username:'fixture'}});
  if (path.endsWith('/runs') && req.method === 'POST') {
    const preview = Number(new URL(req.url,'http://localhost').searchParams.get('maxItems')) === 20;
    const failed = path.includes('failing');
    const id = 'qaRun0' + (++num);
    const run = {id, defaultDatasetId: 'qaData1', status: preview ? 'SUCCEEDED' : 'RUNNING'};
    runs.set(id, {run, readyAt: Date.now() + 35_000, failed});
    return send(201,{data:run});
  }
  if (path.startsWith('/v2/actor-runs/')) {
    const item = runs.get(path.split('/').at(-1));
    if (!item) return send(404,{error:{message:'Fixture run missing'}});
    if (!holdImports && Date.now() > item.readyAt) item.run.status = item.failed ? 'FAILED' : 'SUCCEEDED';
    return send(200,{data:item.run});
  }
  if (path === '/v2/datasets/qaData1/items') return send(200, [
    {id:'qa-java-v52',title:'Junior Java Developer',company:'Synthetic QA Employer',
      description:'Build Java and Spring Boot services with PostgreSQL and Git.',
      applyUrl:'https://example.com/qa-v52', postedAt:new Date().toISOString()},
    {id:'qa-sales-v52',title:'Sales Manager',company:'Synthetic QA Employer',
      description:'Lead a regional sales team and manage account relationships.',
      applyUrl:'https://example.com/qa-v52-sales', postedAt:new Date().toISOString()}
  ]);
  return send(404,{error:{message:'Unknown fixture endpoint'}});
}).listen(3490,'0.0.0.0');
