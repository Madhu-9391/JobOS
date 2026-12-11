/** Local-only bridge. No shell commands, arbitrary URLs, or credentials in files/logs. */
import {createServer} from "node:http";
import {spawn} from "node:child_process";
import {fileURLToPath} from "node:url";
import {existsSync} from "node:fs";
import {join,resolve} from "node:path";
import {homedir} from "node:os";
import {validUuid,validToken} from "./agent-protocol.mjs";
const DEFAULT_PORT=31731;
const ORIGINS=new Set(["http://127.0.0.1:5173","http://localhost:5173"]);
const WORKER=fileURLToPath(new URL("./dist/server.js",import.meta.url));
const AGENT=fileURLToPath(new URL("./desktop-agent.mjs",import.meta.url));
function hasDebugMetadata(){
 const base=process.platform==="win32"?join(process.env.LOCALAPPDATA||join(homedir(),"AppData","Local"),"Google","Chrome","User Data"):
  process.platform==="darwin"?join(homedir(),"Library","Application Support","Google","Chrome"):join(process.env.XDG_CONFIG_HOME||join(homedir(),".config"),"google-chrome");
 return existsSync(join(base,"DevToolsActivePort"));
}
function openChromePermission(){
 if(process.platform!=="win32")throw new Error("Open Chrome settings manually.");
 const paths=[process.env.ProgramFiles,process.env["ProgramFiles(x86)"],process.env.LOCALAPPDATA].filter(Boolean).map(dir=>join(dir,"Google","Chrome","Application","chrome.exe"));
 const exe=paths.find(existsSync);
 if(!exe)throw new Error("Chrome is not installed.");
 const child=spawn(exe,["chrome://inspect/#remote-debugging"],{stdio:"ignore",windowsHide:true,detached:true});
 child.on("error",()=>{});child.unref();
}
export function createHelper({port=DEFAULT_PORT,openPermission=openChromePermission,startAgent=(env)=>spawn(process.execPath,[AGENT],{env,stdio:["ignore","pipe","pipe"],windowsHide:true}),debugReady=hasDebugMetadata,workerReady=()=>existsSync(WORKER)}={}){
 let child=null, state="idle";
 function send(res,code,body){res.writeHead(code,{"Content-Type":"application/json","Cache-Control":"no-store","X-Content-Type-Options":"nosniff"});res.end(JSON.stringify(body));}
 const server=createServer(async(req,res)=>{
  const origin=req.headers.origin;
  if(req.headers.host!=="127.0.0.1:"+port||!ORIGINS.has(origin))return send(res,403,{error:"Untrusted local request"});
  res.setHeader("Access-Control-Allow-Origin",origin);res.setHeader("Vary","Origin");
  if(req.method==="OPTIONS"){
   res.setHeader("Access-Control-Allow-Methods","GET, POST, OPTIONS");
   res.setHeader("Access-Control-Allow-Headers","Content-Type, X-JobOS-Connect");
   res.setHeader("Access-Control-Allow-Private-Network","true");
   res.writeHead(204);return res.end();
  }
  if(req.headers["x-jobos-connect"]!=="1")return send(res,403,{error:"Missing connection intent"});
  if(req.method==="GET"&&req.url==="/status")return send(res,200,{running:!!child,state,browserPermissionEnabled:debugReady(),workerReady:workerReady()});
  if(req.method==="POST"&&req.url==="/permission"){
    try{openPermission();return send(res,202,{opened:true});}
    catch{return send(res,503,{error:"Open chrome://inspect/#remote-debugging in Chrome."});}
  }
  if(req.method!=="POST"||req.url!=="/connect")return send(res,404,{error:"Unknown operation"});
  if(!/^application\/json(?:;|$)/i.test(req.headers["content-type"]||""))return send(res,415,{error:"JSON required"});
  let size=0, data="";
  try{
   for await(const chunk of req){size+=chunk.length;if(size>4096){return send(res,413,{error:"Request too large"});}data+=chunk.toString("utf8");}
   const body=JSON.parse(data);
   if(!validUuid(body?.userId)||!validToken(body?.token)||Object.keys(body).sort().join(",")!=="token,userId")return send(res,400,{error:"Invalid pairing credential"});
   if(!workerReady())return send(res,503,{error:"Local browser worker needs installation"});
   if(!debugReady())return send(res,428,{error:"Enable Chrome remote debugging first"});
   if(child)return send(res,409,{error:"A local agent is already running; wait for its connection"});
   // Only this local JobOS origin can supply a one-time credential. The backend independently
   // authenticates every worker poll. Never accept a caller-supplied executable or server URL.
   const env={...process.env,JOBOS_AGENT_SERVER:origin,JOBOS_AGENT_OWNER:body.userId,
    JOBOS_AGENT_DEVICE_TOKEN:body.token,JOBOS_AGENT_ALLOW_INSECURE_LOOPBACK:"1",
    JOBOS_DESKTOP_BROWSER:"chrome",JOBOS_DESKTOP_CDP_URL:"auto"};
   child=startAgent(env);state="connecting";
   const current=child;
   current.stdout?.on("data",buf=>{if(String(buf).includes("Connected to JobOS"))state="connected";});
   current.stderr?.on("data",()=>{}); // never expose raw diagnostics or tokens
   const exited=()=>{if(child===current){child=null;state="stopped";}};
   current.once("exit",exited);current.once("error",exited);
   return send(res,202,{state:"connecting"});
  }catch{return send(res,400,{error:"Could not start local agent"});}
 });
 server.requestTimeout=10000;server.headersTimeout=5000;
 server.on("close",()=>{if(child)child.kill();});
 return server;
}
if(process.argv[1]&&resolve(fileURLToPath(import.meta.url))===resolve(process.argv[1])){
 const server=createHelper();
 server.on("error",()=>{process.exitCode=1;});
 server.listen(DEFAULT_PORT,"127.0.0.1");
 for(const signal of ["SIGINT","SIGTERM"])process.on(signal,()=>server.close());
}
