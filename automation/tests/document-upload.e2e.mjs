import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { detectAndFillForm } from '../dist/formDetector.js';
const browser = await chromium.launch({headless:true});
try {
 const page = await browser.newPage();
 const url = 'https://fixture.example.test/apply';
 await page.route(url, route => route.fulfill({contentType:'text/html',body:`<label>Resume<input type="file" id="resume" required></label><label>Cover Letter<input type="file" id="letter" required></label><button onclick="window.submits=(window.submits||0)+1;document.body.innerHTML='Your application has been submitted.'">Submit</button>`}));
 const context = {fullName:'Fixture User',email:'fixture@example.test',rawText:'Java',skills:['Java']};
 const job = {title:'Engineer',company:'Fixture',description:'Java'};
 const doc = name => ({fileName:name,mimeType:'application/pdf',base64:Buffer.from('%PDF-1.4\nfixture').toString('base64')});
 await page.goto(url);
 const incomplete = await detectAndFillForm(page,'unknown',context,job,doc('resume.pdf'),false,url);
 assert.equal(incomplete.readyToSubmit,false);
 await page.goto(url);
 const complete = await detectAndFillForm(page,'unknown',context,job,doc('resume.pdf'),false,url,doc('letter.pdf'));
 assert.equal(await page.locator('#resume').evaluate(e=>e.files[0].name),'resume.pdf');
 assert.equal(await page.locator('#letter').evaluate(e=>e.files[0].name),'letter.pdf');
 assert.equal(complete.readyToSubmit,true);
 assert.equal(complete.submitAttempted,false);
 await page.goto(url);
 const blocked = await detectAndFillForm(page,'unknown',context,job,doc('resume.pdf'),true,url);
 assert.equal(blocked.submitAttempted,false);
 await page.goto(url);
 const submitted = await detectAndFillForm(page,'unknown',context,job,doc('resume.pdf'),true,url,doc('letter.pdf'));
 assert.equal(submitted.submitConfirmed,true);
 assert.equal(await page.evaluate(()=>window.submits),1);
 console.log('PASS: distinct required documents uploaded; missing letter blocks submission; fixture receipt verified');
} finally { await browser.close(); }
