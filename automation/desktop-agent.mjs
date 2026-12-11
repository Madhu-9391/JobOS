/** Run on the user's Windows/macOS/Linux desktop, never expose a browser port to the internet. */
import { spawn } from 'node:child_process';
import { createInterface } from 'node:readline/promises';
import { createInterface as lines } from 'node:readline';
import { Writable } from 'node:stream';
import { fileURLToPath } from 'node:url';
import { setTimeout as sleep } from 'node:timers/promises';
import { validUuid,validToken,issueLocalToken,serverOrigin,executeCommand } from './agent-protocol.mjs';
import {startFormAnswerRelay} from './form-answer-relay.mjs';

let worker; let stopped=false; let answerRelay;
function stop(){stopped=true;answerRelay?.close();worker?.kill();}
process.on('SIGINT',stop);process.on('SIGTERM',stop);
async function promptConfig(){
  // The pairing token is not saved to disk or shell history by this program.
  let muted=false;
  const output=new Writable({write(chunk,encoding,done){if(!muted)process.stdout.write(chunk,encoding);done();}});
  const rl=createInterface({input:process.stdin,output,terminal:Boolean(process.stdin.isTTY)});
  try{
    const address=process.env.JOBOS_AGENT_SERVER || (await rl.question('JobOS HTTPS address: ')).trim();
    const ownerId=process.env.JOBOS_AGENT_OWNER || (await rl.question('Account ID from Settings: ')).trim();
    const browser=process.env.JOBOS_DESKTOP_BROWSER || (await rl.question('Browser (chrome/msedge) [chrome]: ')).trim() || 'chrome';
    const cdpUrl=process.env.JOBOS_DESKTOP_CDP_URL || (await rl.question('Authorized browser endpoint [auto]: ')).trim() || 'auto';
    if(cdpUrl!=='auto'){
      const endpoint=new URL(cdpUrl);
      if(!['http:','ws:'].includes(endpoint.protocol)||!['127.0.0.1','localhost','[::1]'].includes(endpoint.hostname)||!endpoint.port||endpoint.username||endpoint.password||endpoint.search||endpoint.hash)throw new Error('Use an explicitly authorized loopback browser debugging endpoint.');
    }
    let token=process.env.JOBOS_AGENT_DEVICE_TOKEN;
    if(!token){process.stdout.write('Device token from Settings (hidden): ');muted=true;token=(await rl.question('')).trim();muted=false;process.stdout.write('\n');}
    if(!validUuid(ownerId)||!validToken(token)||!['chrome','msedge'].includes(browser))throw new Error('Invalid account ID, device token or browser.');
    return {origin:serverOrigin(address,process.env.JOBOS_AGENT_ALLOW_INSECURE_LOOPBACK==='1'),ownerId,browser,cdpUrl,token};
  }finally{rl.close();}
}
async function startWorker(config,localToken){
  const env={...process.env,JOBOS_DESKTOP_BROWSER:config.browser,JOBOS_DESKTOP_OWNER:config.ownerId,JOBOS_DESKTOP_CDP_URL:config.cdpUrl,
    AUTOMATION_API_TOKEN:localToken,JOBOS_FORM_ANSWER_URL:'http://127.0.0.1:'+answerRelay.port+'/answer',PORT:'0',JOBOS_BROWSER_MAX_SESSIONS:process.env.JOBOS_DESKTOP_MAX_SESSIONS||'4'};
  delete env.JOBOS_AGENT_DEVICE_TOKEN; // local browser worker must never receive the hosted device credential
  delete env.JOBOS_AGENT_SERVER;
  worker=spawn(process.execPath,[fileURLToPath(new URL('./dist/server.js',import.meta.url))],{env,stdio:['ignore','pipe','pipe'],windowsHide:true});
  worker.stderr.on('data',()=>{}); // never echo raw browser diagnostics that might contain personal data
  const reader=lines({input:worker.stdout});
  return await new Promise((resolve,reject)=>{
    const timer=setTimeout(()=>reject(new Error('Local browser worker did not start. Run npm ci and npm run build first.')),15000);
    worker.once('error',()=>{clearTimeout(timer);reject(new Error('Local browser worker could not start.'));});
    worker.once('exit',()=>{clearTimeout(timer);stopped=true;reject(new Error('Local browser worker exited.'));});
    reader.on('line',line=>{const match=/^JOBOS_AUTOMATION_PORT=(\d+)$/.exec(line);if(match){clearTimeout(timer);resolve(Number(match[1]));}});
  });
}
async function relay(config,route,body,timeout=15000){
  return fetch(`${config.origin}/api/browser-agent/worker/${route}`,{method:'POST',headers:{'X-JobOS-Device-Token':config.token,'Content-Type':'application/json'},body:body==null?undefined:JSON.stringify(body),redirect:'error',signal:AbortSignal.timeout(timeout)});
}
async function main(){
  const config=await promptConfig(),localToken=issueLocalToken();
  answerRelay=await startFormAnswerRelay(localToken,body=>relay(config,"form-answer",body,25000));
  const localPort=await startWorker(config,localToken);
  console.log('Local browser worker ready. Keep this window open; only your paired account can send browser tasks.');
  let backoff=2000,connected=false;
  while(!stopped){
    try{
      const response=await relay(config,'poll');
      if(response.status===401){console.error('Desktop pairing is revoked or invalid. Pair again in JobOS Settings.');break;}
      if(response.status===503){if(connected)console.log('Desktop route disabled or unavailable; waiting.');connected=false;await sleep(10000);continue;}
      if(response.status!==200&&response.status!==204)throw new Error('Poll failed');
      if(!connected)console.log('Connected to JobOS. Waiting for authorized work.');connected=true;backoff=2000;
      if(response.status===204){await sleep(2000);continue;}
      const command=await response.json();
      let result;
      try{answerRelay.activate(command);result=await executeCommand(command,{ownerId:config.ownerId,localPort,localToken});}
      catch{if(validUuid(command?.commandId))result={commandId:command.commandId,httpStatus:400,body:null};}
      answerRelay.clear();
      if(result){
        // Retry only reporting the same result; never repeat the browser operation.
        for(let attempt=0;attempt<3&&!stopped;attempt++){
          try{
            const report=await relay(config,'result',result);
            if(report.status===204||report.status===409)break;
            if(report.status===401){stopped=true;break;}
          }catch{/* network interrupted: retry the identical result only */}
          if(attempt===2)console.error('Result delivery unconfirmed. Check the employer page before any retry.');
          else await sleep(1000*(attempt+1));
        }
      }
    }catch{if(connected)console.error('Connection interrupted; reconnecting. Browser actions are not replayed.');connected=false;await sleep(backoff);backoff=Math.min(backoff*2,30000);}
  }
}
try{await main();}catch(error){console.error(error instanceof Error?error.message:'Desktop agent failed');process.exitCode=1;}finally{stop();}
