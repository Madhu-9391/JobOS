import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { once } from 'node:events';
import { randomUUID } from 'node:crypto';
import { allowedCommand,issueLocalToken,validToken,serverOrigin,validateCommand,executeCommand } from '../agent-protocol.mjs';

const owner=randomUUID(), session=randomUUID();
const command=(overrides={})=>({commandId:randomUUID(),method:'POST',path:'/automate/session',body:{ownerId:owner},expiresAt:new Date(Date.now()+60_000).toISOString(),...overrides});

test('desktop protocol is a strict allowlist, not an arbitrary HTTP relay',()=>{
  assert.ok(allowedCommand('POST','/automate/session'));
  assert.ok(allowedCommand('POST','/automate/profile-sync/session'));
  assert.ok(allowedCommand('GET',`/automate/session/${session}`));
  for(const suffix of ['continue','refill','profile-resume-upload','submit','discard'])assert.ok(allowedCommand('POST',`/automate/session/${session}/${suffix}`));
  for(const path of ['https://example.org','/health','/automate/session/../health',`/automate/session/${session}/interaction`,`/automate/session/${session}/submit?force=true`])assert.equal(allowedCommand('POST',path),false);
  assert.equal(allowedCommand('DELETE',`/automate/session/${session}`),false);
});
test('credentials use random 256-bit values; public relay requires root HTTPS origin',()=>{
  const a=issueLocalToken(),b=issueLocalToken();assert.ok(validToken(a));assert.notEqual(a,b);assert.equal(Buffer.from(a,'base64url').length,32);
  assert.equal(serverOrigin('https://jobos.example.org'),'https://jobos.example.org');
  for(const origin of ['http://example.org','https://example.org/a','https://user:pass@example.org','https://example.org/?x=y','https://example.org/#x'])assert.throws(()=>serverOrigin(origin));
  assert.throws(()=>serverOrigin('http://127.0.0.1:18080'));
  assert.equal(serverOrigin('http://127.0.0.1:18080',true),'http://127.0.0.1:18080');
});
test('expired, wrong-owner, and unexpected GET bodies are rejected before browser access',async()=>{
  assert.throws(()=>validateCommand(command({expiresAt:new Date(Date.now()-100).toISOString()}),owner));
  assert.throws(()=>validateCommand(command({body:{ownerId:randomUUID()}}),owner));
  assert.throws(()=>validateCommand(command({method:'GET',path:`/automate/session/${session}`,body:{}}),owner));
  let calls=0;
  await assert.rejects(executeCommand(command({path:'http://example.org'}),{ownerId:owner,localPort:3101,localToken:issueLocalToken(),fetchImpl:async()=>{calls++;}}));
  assert.equal(calls,0);
});
test('authorized creation reaches real loopback HTTP worker and returns its actual result',async()=>{
  const token=issueLocalToken();let requests=0;
  const server=createServer(async(req,res)=>{
    requests++;assert.equal(req.url,'/automate/session');assert.equal(req.method,'POST');assert.equal(req.headers.authorization,`Bearer ${token}`);
    const chunks=[];for await(const chunk of req)chunks.push(chunk);assert.equal(JSON.parse(Buffer.concat(chunks)).ownerId,owner);
    res.setHeader('content-type','application/json');res.end(JSON.stringify({id:session,status:'AWAITING_REVIEW'}));
  });
  server.listen(0,'127.0.0.1');await once(server,'listening');
  try{const work=command();const result=await executeCommand(work,{ownerId:owner,localPort:server.address().port,localToken:token});assert.deepEqual(result,{commandId:work.commandId,httpStatus:200,body:{id:session,status:'AWAITING_REVIEW'}});assert.equal(requests,1);}
  finally{await new Promise(resolve=>server.close(resolve));}
});
test('worker redirects and non-JSON results fail closed without forwarding local token',async()=>{
  let requests=0;
  const server=createServer((req,res)=>{requests++;res.statusCode=302;res.setHeader('location','/unexpected');res.end();});
  server.listen(0,'127.0.0.1');await once(server,'listening');
  try{const work=command();const result=await executeCommand(work,{ownerId:owner,localPort:server.address().port,localToken:issueLocalToken()});assert.equal(result.httpStatus,502);assert.equal(requests,1);}
  finally{await new Promise(resolve=>server.close(resolve));}
});
