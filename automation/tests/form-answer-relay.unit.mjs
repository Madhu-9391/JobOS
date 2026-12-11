import test from "node:test";
import assert from "node:assert/strict";
import {randomUUID} from "node:crypto";
import {startFormAnswerRelay} from "../form-answer-relay.mjs";
import {issueLocalToken} from "../agent-protocol.mjs";
test("answer relay scopes requests to authorized application command",async()=>{
 const token=issueLocalToken(),id=randomUUID();let forwarded=0;
 const relay=await startFormAnswerRelay(token,async body=>{forwarded++;assert.equal(body.commandId,id);assert.equal(body.model,undefined);return new Response(JSON.stringify({answer:"Fixture answer"}),{status:200});});
 const data={question:"Why this role?",background:"Fixture Java",title:"Engineer",company:"Fixture",description:"Java APIs"};
 const request=(body=data,auth=token)=>fetch("http://127.0.0.1:"+relay.port+"/answer",{method:"POST",headers:{Authorization:"Bearer "+auth,"Content-Type":"application/json"},body:JSON.stringify(body)});
 try{
  assert.equal((await request()).status,403);
  relay.activate({method:"POST",path:"/automate/profile-sync/session",commandId:id,expiresAt:new Date(Date.now()+90000).toISOString()});
  assert.equal((await request()).status,403);
  relay.activate({method:"POST",path:"/automate/session",commandId:id,expiresAt:new Date(Date.now()+90000).toISOString()});
  assert.equal((await request(data,"bad")).status,403);
  assert.equal((await request({...data,model:"other"})).status,400);
  const res=await request();assert.equal(res.status,200);assert.equal((await res.json()).answer,"Fixture answer");assert.equal(forwarded,1);
  relay.clear();assert.equal((await request()).status,403);
 }finally{relay.close();}
});
