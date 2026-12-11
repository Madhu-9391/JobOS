import assert from 'node:assert/strict';
import { test } from 'node:test';
import { classifyDocumentField } from '../dist/documentField.js';
test('document selection keeps resume and cover letter separate', () => {
 for (const label of ['coverLetter','Cover Letter','cover_letter','cover-letter']) assert.equal(classifyDocumentField(label),'coverLetter');
 for (const label of ['Resume / CV upload','Résumé','curriculum vitae','cv']) assert.equal(classifyDocumentField(label),'resume');
 for (const label of ['attachment','resume and cover letter','certificate']) assert.equal(classifyDocumentField(label),undefined);
});
