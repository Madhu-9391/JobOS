import { randomBytes } from 'node:crypto';
const UUID = '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}';
const session = new RegExp(`^/automate/session/(${UUID})$`);
const action = new RegExp(`^/automate/session/(${UUID})/(continue|refill|profile-resume-upload|submit|discard)$`);
export const validUuid = value => typeof value === 'string' && new RegExp(`^${UUID}$`).test(value);
export const validToken = value => typeof value === 'string' && /^[A-Za-z0-9_-]{43}$/.test(value);
export const issueLocalToken = () => randomBytes(32).toString('base64url');
export const isCreate = (method, path) => method === 'POST' && ['/automate/session', '/automate/profile-sync/session'].includes(path);
export function allowedCommand(method, path) {
  return typeof path === 'string' && (isCreate(method,path) || (method === 'GET' && session.test(path)) || (method === 'POST' && action.test(path)));
}
export function serverOrigin(value, allowLoopback = false) {
  const url = new URL(value);
  const local = allowLoopback && url.protocol === 'http:' && ['127.0.0.1','localhost','[::1]'].includes(url.hostname);
  if ((!local && url.protocol !== 'https:') || url.username || url.password || url.search || url.hash || url.pathname !== '/') throw new Error('Use the root HTTPS address of your JobOS server.');
  return url.origin;
}
export function validateCommand(command, ownerId, now = Date.now()) {
  if (!command || !validUuid(command.commandId) || !allowedCommand(command.method, command.path)) throw new Error('Invalid browser command');
  const expiry = Date.parse(command.expiresAt);
  // Never begin a stale command or one with a suspiciously long validity window.
  if (!Number.isFinite(expiry) || expiry - now < 5_000 || expiry - now > 180_000) throw new Error('Expired browser command');
  if (isCreate(command.method,command.path) && (!command.body || command.body.ownerId !== ownerId)) throw new Error('Browser command belongs to another account');
  if (command.method === 'GET' && command.body != null) throw new Error('Unexpected command body');
  return expiry;
}
export async function executeCommand(command, { ownerId, localPort, localToken, fetchImpl = fetch, now = Date.now() }) {
  const expiry=validateCommand(command,ownerId,now);
  if (!Number.isInteger(localPort) || localPort<1 || localPort>65535 || !validToken(localToken)) throw new Error('Invalid local browser service');
  try {
    const res=await fetchImpl(`http://127.0.0.1:${localPort}${command.path}`, {
      method:command.method, headers:{Authorization:`Bearer ${localToken}`,'Content-Type':'application/json'},
      body:command.body==null?undefined:JSON.stringify(command.body), redirect:'error',
      signal:AbortSignal.timeout(Math.max(1000,Math.min(expiry-Date.now()-1000,140_000))),
    });
    if (res.status===204) return {commandId:command.commandId,httpStatus:204,body:null};
    if (!res.ok) {
      let body=null;
      if (res.status===428 || res.status===503) {
        const reader=res.body?.getReader();
        if(reader){let size=0;const chunks=[];
          try{while(true){const {done,value}=await reader.read();if(done)break;size+=value.byteLength;if(size>4096){await reader.cancel();break;}chunks.push(Buffer.from(value));}
            if(size<=4096){const code=JSON.parse(Buffer.concat(chunks).toString("utf8"))?.code;if(["CURRENT_BROWSER_REQUIRED","BROWSER_CAPACITY"].includes(code))body={code};}
          }catch{}finally{reader.releaseLock();}
        }
      }
      return {commandId:command.commandId,httpStatus:res.status,body};
    }
    // A browser screenshot or unexpected remote page must not consume unbounded relay memory.
    if (!res.body) return {commandId:command.commandId,httpStatus:502,body:null};
    const reader=res.body.getReader(), chunks=[]; let size=0;
    try {
      while(true){ const {done,value}=await reader.read(); if(done)break; size+=value.byteLength;
        if(size>14_000_000){await reader.cancel();return {commandId:command.commandId,httpStatus:502,body:null};} chunks.push(Buffer.from(value)); }
    } finally {reader.releaseLock();}
    const body=JSON.parse(Buffer.concat(chunks).toString('utf8'));
    return {commandId:command.commandId,httpStatus:res.status,body};
  } catch {return {commandId:command.commandId,httpStatus:502,body:null};}
}
