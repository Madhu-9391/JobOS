import { apiClient } from "./client";
export interface BrowserAgentStatus {
  enabled: boolean;
  paired: boolean;
  online: boolean;
  deviceId: string | null;
  label: string | null;
  lastSeenAt: string | null;
}
export interface BrowserAgentPairing {
  deviceId: string;
  userId: string;
  token: string;
}
export async function getBrowserAgentStatus(): Promise<BrowserAgentStatus> {
  const {data}=await apiClient.get<BrowserAgentStatus>("/api/browser-agent/status");return data;
}
export async function pairBrowserAgent(label:string): Promise<BrowserAgentPairing> {
  const {data}=await apiClient.post<BrowserAgentPairing>("/api/browser-agent/pair",{label});return data;
}
export async function revokeBrowserAgent(): Promise<void> {
  await apiClient.delete("/api/browser-agent/device");
}

const HELPER="http://127.0.0.1:31731";
export type LocalBrowserHelperStatus={running:boolean;state:string;browserPermissionEnabled:boolean;workerReady:boolean};
async function helperRequest<T>(path:string,body?:unknown):Promise<T>{
  let response:Response;
  try{
    response=await fetch(HELPER+path,{method:body===undefined?"GET":"POST",credentials:"omit",
      headers:{"X-JobOS-Connect":"1",...(body===undefined?{}:{"Content-Type":"application/json"})},
      body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(8000),cache:"no-store",redirect:"error"});
  }catch{throw new Error("Local JobOS helper is unavailable. Open Connect JobOS Browser from your desktop.");}
  const data=await response.json();
  if(!response.ok)throw new Error(typeof data.error==="string"?data.error:"Local connection failed.");
  return data as T;
}
export const getLocalBrowserHelperStatus=()=>helperRequest<LocalBrowserHelperStatus>("/status");
export const openBrowserPermissionSettings=()=>helperRequest<{opened:boolean}>("/permission",{});
let connectionInFlight:Promise<void>|null=null;
export function connectCurrentBrowser():Promise<void>{
  if(connectionInFlight)return connectionInFlight;
  connectionInFlight=(async()=>{
    const existing=await getBrowserAgentStatus();
    if(!existing.enabled)throw new Error("Local browser connections are disabled on the server.");
    if(existing.online)return;
    const helper=await getLocalBrowserHelperStatus();
    if(!helper.workerReady)throw new Error("Local JobOS worker needs installation.");
    if(!helper.browserPermissionEnabled)throw new Error("Enable Chrome Remote Debugging once, then click Connect browser again.");
    if(!helper.running){
      // Only a user-initiated Connect click rotates an unused/offline device credential.
      // Do not replace a live agent or one that has handled an application without explicit disconnect.
      if(existing.paired){
        if(existing.lastSeenAt)throw new Error("The previous device was used before. Disconnect it after checking any unfinished application, then reconnect.");
        await revokeBrowserAgent();
      }
      const paired=await pairBrowserAgent("My desktop");
      await helperRequest("/connect",{userId:paired.userId,token:paired.token});
    }
    for(let i=0;i<20;i++){
      if((await getBrowserAgentStatus()).online)return;
      await new Promise(resolve=>setTimeout(resolve,1000));
    }
    throw new Error("The desktop agent did not connect. Check the local helper and try again.");
  })().finally(()=>{connectionInFlight=null;});
  return connectionInFlight;
}
export function browserConnectError(error:unknown){
  return error instanceof Error?error.message:"Could not connect your browser.";
}
