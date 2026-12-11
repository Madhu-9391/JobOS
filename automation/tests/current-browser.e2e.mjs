import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { mkdtemp, rm } from "node:fs/promises";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { chromium } from "playwright";
const root=await mkdtemp(join(tmpdir(),"jobos-cdp-fixture-"));
const portal=createServer((req,res)=>{
  res.setHeader("Content-Type","text/html");
  res.end("<html><input name='fullName'><input name='email'><input type='file' name='resume'></html>");
});
await new Promise(resolve=>portal.listen(0,"127.0.0.1",resolve));
const origin="http://127.0.0.1:"+portal.address().port;
const reserve=createServer();
await new Promise(resolve=>reserve.listen(0,"127.0.0.1",resolve));
const port=reserve.address().port;
await new Promise(resolve=>reserve.close(resolve));
const owner=randomUUID();
process.env.JOBOS_DESKTOP_BROWSER="chrome";
process.env.JOBOS_DESKTOP_OWNER=owner;
process.env.JOBOS_BROWSER_MAX_SESSIONS="4";
process.env.JOBOS_DESKTOP_CDP_URL="http://127.0.0.1:"+port;
const {browserSessionManager:manager}=await import("../dist/browserSessionManager.js");
let ctx,session;
const additional=[];
try {
  ctx=await chromium.launchPersistentContext(root,{channel:"chrome",headless:true,args:["--remote-debugging-port="+port,"--remote-debugging-address=127.0.0.1"]});
  const original=ctx.pages()[0];
  await original.goto(origin);
  await original.evaluate(()=>localStorage.setItem("synthetic-login","signed-in"));
  await ctx.addCookies([{name:"test-login",value:"fixture-only",url:origin}]);
  const validate=async target=>assert.equal(new URL(target).origin,origin);
  await assert.rejects(manager.createSession(origin,validate,randomUUID()),/another JobOS account/);
  session=await manager.createSession(origin,validate,owner);
  assert.equal(await session.page.evaluate(()=>localStorage.getItem("synthetic-login")),"signed-in");
  assert.equal(await session.page.evaluate(()=>document.cookie),"test-login=fixture-only");
  await session.page.locator("[name=fullName]").fill("Synthetic Candidate");
  await session.page.locator("[name=email]").fill("fixture@example.org");
  await session.page.locator("[name=resume]").setInputFiles({name:"fixture.pdf",mimeType:"application/pdf",buffer:Buffer.from("%PDF-1.4\nfixture")});
  assert.equal(await session.page.locator("[name=fullName]").inputValue(),"Synthetic Candidate");
  assert.equal(await session.page.locator("[name=email]").inputValue(),"fixture@example.org");
  assert.equal(await session.page.locator("[name=resume]").evaluate(el=>el.files[0].name),"fixture.pdf");
  for(let i=0;i<3;i++){
    const next=await manager.createSession(origin,validate,owner);additional.push(next);
    assert.equal(await next.page.evaluate(()=>localStorage.getItem("synthetic-login")),"signed-in");
    await next.page.locator("[name=fullName]").fill("Candidate "+i);
  }
  await assert.rejects(manager.createSession(origin,validate,owner),/capacity/);
  assert.equal(await session.page.locator("[name=fullName]").inputValue(),"Synthetic Candidate");
  // Manual closure of one application must immediately release only its own slot.
  await additional[0].page.close();
  const replacement=await manager.createSession(origin,validate,owner);additional.push(replacement);
  await replacement.page.locator("[name=fullName]").fill("Replacement");
  assert.equal(await additional[1].page.locator("[name=fullName]").inputValue(),"Candidate 1");
  await manager.closeSession(session.id,"EXPIRED"); session=undefined;
  for(const next of additional)await manager.closeSession(next.id,"EXPIRED");
  additional.length=0;
  assert.equal(original.isClosed(),false);
  assert.equal(await original.evaluate(()=>localStorage.getItem("synthetic-login")),"signed-in");
  assert.equal(await original.locator("[name=fullName]").inputValue(),"");
  await assert.rejects(async()=>{delete process.env.JOBOS_DESKTOP_CDP_URL;await manager.createSession(origin,validate,owner)},/Authorize your existing browser/);
  console.log("PASS: four simultaneous authenticated tabs, capacity guard, closing one tab releases its slot, replacement succeeds, other tabs and original login preserved.");
} finally {
  if(session)await manager.closeSession(session.id,"EXPIRED");
  for(const next of additional)await manager.closeSession(next.id,"EXPIRED");
  if(ctx)await ctx.close();
  await new Promise(resolve=>portal.close(resolve));
  await rm(root,{recursive:true,force:true,maxRetries:5,retryDelay:200});
}
