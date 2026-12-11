import {test} from "node:test";
import assert from "node:assert/strict";
import {EventEmitter,once} from "node:events";
import {createServer} from "node:http";
import {randomUUID} from "node:crypto";
import {createHelper} from "../browser-helper.mjs";
import {issueLocalToken} from "../agent-protocol.mjs";
test("one-click bridge rejects unknown origins and missing intent, accepts only local user-supplied credentials",async()=>{
 const reserve=createServer();reserve.listen(0,"127.0.0.1");await once(reserve,"listening");
 const port=reserve.address().port;await new Promise(resolve=>reserve.close(resolve));
 let started=0,opened=0,ready=false;
 const userId=randomUUID(),token=issueLocalToken();
 const child=new EventEmitter();child.kill=()=>{child.emit("exit");};
 const server=createHelper({port,workerReady:()=>true,debugReady:()=>ready,openPermission:()=>opened++,startAgent:env=>{
  started++;assert.equal(env.JOBOS_AGENT_OWNER,userId);assert.equal(env.JOBOS_AGENT_DEVICE_TOKEN,token);
  assert.equal(env.JOBOS_AGENT_SERVER,"http://127.0.0.1:5173");assert.equal(env.JOBOS_DESKTOP_CDP_URL,"auto");
  return child;
 }});
 server.listen(port,"127.0.0.1");await once(server,"listening");
 const url="http://127.0.0.1:"+port;
 const headers={Origin:"http://127.0.0.1:5173","X-JobOS-Connect":"1","Content-Type":"application/json"};
 const connect=(h=headers,data={userId,token})=>fetch(url+"/connect",{method:"POST",headers:h,body:JSON.stringify(data)});
 try{
  assert.equal((await connect({...headers,Origin:"https://untrusted.example"})).status,403);
  assert.equal((await connect({Origin:headers.Origin,"Content-Type":"application/json"})).status,403);
  assert.equal((await connect(headers,{userId,token,server:"https://evil.example"})).status,400);
  assert.equal((await connect()).status,428);
  assert.equal(started,0);
  assert.equal((await fetch(url+"/permission",{method:"POST",headers,body:"{}"})).status,202);
  assert.equal(opened,1);
  ready=true;
  const response=await connect();
  assert.equal(response.status,202);assert.equal((await response.text()).includes(token),false);assert.equal(started,1);
  assert.equal((await connect()).status,409);assert.equal(started,1);
  assert.equal((await (await fetch(url+"/status",{headers})).json()).running,true);
  child.emit("exit");assert.equal((await (await fetch(url+"/status",{headers})).json()).running,false);
 }finally{await new Promise(resolve=>server.close(resolve));}
});
