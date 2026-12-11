import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { mkdtemp, rm } from "node:fs/promises";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { chromium } from "playwright";

const root = await mkdtemp(join(tmpdir(), "jobos-browser-test-"));
const owner = randomUUID();
process.env.JOBOS_DESKTOP_OWNER = owner;
process.env.JOBOS_DESKTOP_BROWSER ||= "chrome";
const portal = createServer((req, res) => res.end("JobOS sandbox portal"));
await new Promise(resolve => portal.listen(0, "127.0.0.1", resolve));
const url = "http://127.0.0.1:" + portal.address().port;
const validate = async target => assert.equal(new URL(target).origin, url);
const reserve = createServer();
await new Promise(resolve => reserve.listen(0, "127.0.0.1", resolve));
const debugPort = reserve.address().port;
await new Promise(resolve => reserve.close(resolve));
process.env.JOBOS_DESKTOP_CDP_URL = "http://127.0.0.1:" + debugPort;
const { browserSessionManager: manager } = await import("../dist/browserSessionManager.js");
const openBrowser = () => chromium.launchPersistentContext(root, {
  channel: process.env.JOBOS_DESKTOP_BROWSER,
  headless: true,
  args: ["--remote-debugging-port=" + debugPort, "--remote-debugging-address=127.0.0.1"],
});
let session, context;
try {
  context = await openBrowser();
  await assert.rejects(manager.createSession(url, validate, randomUUID()), /another JobOS account/);
  session = await manager.createSession(url, validate, owner);
  await session.page.evaluate(() => localStorage.setItem("synthetic-login", "signed-in"));
  await manager.closeSession(session.id, "EXPIRED");
  session = undefined;
  await context.close();
  context = await openBrowser();
  session = await manager.createSession(url, validate, owner);
  assert.equal(await session.page.evaluate(() => localStorage.getItem("synthetic-login")), "signed-in");
  console.log("Desktop session owner check and persistent sign-in state passed");
} finally {
  if (session) await manager.closeSession(session.id, "EXPIRED");
  if (context) await context.close();
  await new Promise(resolve => portal.close(resolve));
  await rm(root, { recursive: true, force: true, maxRetries: 3 });
}
