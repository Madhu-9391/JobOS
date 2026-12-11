import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { detectAndFillForm } from '../dist/formDetector.js';
const browser = await chromium.launch({headless:true});
const resume = {fullName:'Fixture User', email:'fixture@example.test', rawText:'Java', skills:['Java']};
try {
  const page = await browser.newPage();
  await page.route('https://fixture.example.test/**', route => route.fulfill({contentType:'text/html',body:'<button>Next</button><button onclick="window.submissions=(window.submissions||0)+1">Submit</button>'}));
  await page.goto('https://fixture.example.test/application');
  const result = await detectAndFillForm(page,'unknown',resume,{title:'Engineer',company:'Fixture',description:'Java'},undefined,true);
  assert.equal(result.readyToSubmit,false);
  assert.equal(result.submitAttempted,false);
  assert.equal(result.blockedReason,'USER_INPUT');
  assert.equal(await page.evaluate(()=>window.submissions||0),0);
  console.log('PASS: a stalled pagination step cannot fall through to automatic submission');
} finally { await browser.close(); }
