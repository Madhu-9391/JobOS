import {createServer} from "node:http";
import {spawn} from "node:child_process";
import {once} from "node:events";
import {randomUUID} from "node:crypto";
import {issueLocalToken} from "./agent-protocol.mjs";
import assert from "node:assert/strict";
let polls=0;
const token=issueLocalToken(),owner=randomUUID();
const server=createServer((req,res)=>{
 if(req.url!=="/api/browser-agent/worker/poll"||req.headers["x-jobos-device-token"]!==token){res.statusCode=401;res.end();return;}
 polls++;res.statusCode=polls>=2?401:204;res.end();
});
server.listen(0,"127.0.0.1");await once(server,"listening");
const env={...process.env,JOBOS_AGENT_SERVER:"http://127.0.0.1:"+server.address().port,JOBOS_AGENT_ALLOW_INSECURE_LOOPBACK:"1",
 JOBOS_AGENT_OWNER:owner,JOBOS_AGENT_DEVICE_TOKEN:token,JOBOS_DESKTOP_BROWSER:"chrome",JOBOS_DESKTOP_CDP_URL:"auto"};
const child=spawn(process.execPath,["desktop-agent.mjs"],{cwd:process.cwd(),env,stdio:["ignore","pipe","pipe"],windowsHide:true});
let output="";child.stdout.on("data",d=>output+=d.toString());child.stderr.on("data",d=>output+=d.toString());
const timer=setTimeout(()=>child.kill(),20000);
try{
 const [exitCode]=await once(child,"exit");
 assert.equal(exitCode,0);assert.ok(polls>=2);assert.ok(output.includes("Connected to JobOS"));assert.ok(!output.includes(token));
 console.log("PASS: actual windowless desktop agent started its worker, authenticated to a synthetic loopback server, polled and exited on revocation. No browser navigation or real account used.");
}finally{clearTimeout(timer);await new Promise(resolve=>server.close(resolve));}
