import assert from "node:assert/strict";
import { chromium } from "playwright";
import { submitAndCheckReceipt } from "../dist/submissionReceipt.js";

const browser = await chromium.launch({ ...(process.env.JOBOS_TEST_BROWSER_CHANNEL ? { channel: process.env.JOBOS_TEST_BROWSER_CHANNEL } : {}), headless: true });
try {
  const page = await browser.newPage();
  await page.setContent('<p>Thank you for applying.</p><button onclick="window.clicks=(window.clicks||0)+1">Submit</button>');
  const button = page.getByRole("button");
  assert.equal(await submitAndCheckReceipt(page, page, button), false);
  await assert.rejects(submitAndCheckReceipt(page, page, button), /already attempted/);
  assert.equal(await page.evaluate(() => window.clicks), 1);

  const embedded = await browser.newPage();
  await embedded.setContent('<iframe></iframe>');
  const frame = embedded.frames()[1];
  await frame.setContent('<button>Submit</button><p></p>');
  await frame.evaluate(() => document.querySelector("button").onclick = () => {
    setTimeout(() => document.querySelector("p").textContent = "Your application has been submitted.", 300);
  });
  assert.equal(await submitAndCheckReceipt(embedded, frame, frame.getByRole("button")), true);
  console.log("Passed stale receipt, duplicate click, and delayed iframe receipt checks.");
} finally {
  await browser.close();
}
