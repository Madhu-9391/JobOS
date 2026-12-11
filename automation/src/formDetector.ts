import { classifyDocumentField } from "./documentField.js";
import type { Frame, Locator, Page } from "playwright";
import { submitAndCheckReceipt } from "./submissionReceipt.js";
import { preparePortalResume } from "./profileResumeUpload.js";
import type { AtsPlatform, DetectedField, ResumeAttachment, ResumeContext } from "./types.js";
import { PLATFORM_CONFIGS } from "./platforms/platformConfigs.js";
import { generateOpenEndedAnswer, tryDeterministicAnswer } from "./answerGenerator.js";

const CAPTCHA_SELECTORS = [
  'iframe[src*="recaptcha"]', 'iframe[src*="hcaptcha"]', "[data-sitekey]", ".g-recaptcha",
  'iframe[title*="challenge" i]',
];
const MFA_TEXT_PATTERNS = [/verification code/i, /two-factor/i, /one-time (?:code|password)/i, /enter the code/i];
const HUMAN_CONFIRMATION_PATTERNS = [
  /agree to (the )?(terms|privacy|conditions)/i, /consent to/i, /certify that/i,
  /i hereby (?:confirm|declare|acknowledge)/i, /electronic signature/i,
  /equal employment opportunity/i, /voluntary self-identification/i,
  /disability status/i, /veteran status/i, /race|ethnicity|gender identity/i,
];
const NEXT_BUTTON = /^(next(?: page| step| section)?|continue(?: application| to (?:next step|next section|application|questions|experience|education|review|profile|work history))?|save and continue|save & continue|review application|proceed)$/i;
const SUBMIT_BUTTON = /^(submit|submit application|send application|finish application|apply now)$/i;

export interface FillResult {
  detectedFields: DetectedField[];
  blockedReason: "CAPTCHA" | "MFA" | "USER_INPUT" | null;
  unresolvedRequiredFields: string[];
  pagesVisited: number;
  readyToSubmit: boolean;
  submitConfirmed: boolean;
  submitAttempted: boolean;
  message: string;
}

export async function detectAndFillForm(
  page: Page,
  platform: AtsPlatform,
  resume: ResumeContext,
  jobContext: { title: string; company: string; description: string },
  attachment?: ResumeAttachment,
  autoSubmit = false,
  authorizedApplicationUrl = page.url(),
  coverLetterAttachment?: ResumeAttachment,
): Promise<FillResult> {
  const allFields: DetectedField[] = [];
  const unresolved = new Set<string>();
  let pagesVisited = 0;
  let blockedReason: FillResult["blockedReason"] = null;
  let submitAttempted = false;
  let submitConfirmed = false;
  let message = "The form was inspected. Review the filled values and unresolved questions.";
  const authorizedOrigin = new URL(authorizedApplicationUrl).origin;
  const destinationChanged = () => autoSubmit && new URL(page.url()).origin !== authorizedOrigin;
  if (destinationChanged()) return {
    detectedFields: [], blockedReason: "USER_INPUT", unresolvedRequiredFields: [], pagesVisited: 1,
    readyToSubmit: false, submitConfirmed: false, submitAttempted: false,
    message: "The portal redirected to a different site. Review the destination before continuing.",
  };

  if (autoSubmit && !(await detectBlocker(page))) {
    const checkpoint = await preparePortalResume(page, attachment, detectBlocker);
    if (checkpoint) return {
      detectedFields: [], blockedReason: "USER_INPUT", unresolvedRequiredFields: [checkpoint],
      pagesVisited: 1, readyToSubmit: false, submitConfirmed: false, submitAttempted: false, message: checkpoint,
    };
  }

  // Walk bounded, ordinary pagination controls only. We never click consent/terms or try to
  // bypass CAPTCHA, MFA, account walls, bot checks, or human verification.
  for (let step = 0; step < 12; step++) {
    pagesVisited++;
    if (destinationChanged()) { blockedReason = "USER_INPUT"; message = "The application moved to a different site. Review the destination."; break; }
    const blocker = await detectBlocker(page);
    if (blocker) { blockedReason = blocker; message = `Stopped at ${blocker}. Complete that step manually.`; break; }

    const context = await chooseFormContext(page, platform);
    const fields = await fillCurrentPage(context, resume, jobContext, attachment, coverLetterAttachment);
    allFields.push(...fields);
    for (const f of fields) {
      if (f.required && (!f.filledValue || f.needsHuman)) unresolved.add(`${f.label}${f.reason ? ` (${f.reason})` : ""}`);
    }

    const next = await findButton(context, NEXT_BUTTON);
    if (!next) break;
    if (unresolved.size > 0) {
      message = "This form has required questions or consent fields that need your review before continuing.";
      break;
    }
    const beforeUrl = page.url();
    const beforeText = await context.locator("body").innerText().catch(() => "");
    try {
      await next.click({ timeout: 5000 });
      await page.waitForTimeout(900);
      if (await detectBlocker(page)) { blockedReason = await detectBlocker(page); break; }
      const afterContext = await chooseFormContext(page, platform);
      const afterText = await afterContext.locator("body").innerText().catch(() => "");
      if (page.url() === beforeUrl && afterText === beforeText) {
        blockedReason = "USER_INPUT";
        message = "The next-step control did not advance the form. Complete this step manually.";
        break;
      }
    } catch {
      blockedReason = "USER_INPUT";
      message = "The next-step control could not be activated safely. Complete this step manually.";
      break;
    }
    if (step === 11) { blockedReason = "USER_INPUT"; message = "Reached the safe 12-step navigation limit. Review and continue manually."; }
  }

  // Re-scan required state on the final visible page. This catches required controls which are
  // generated only after the previous page is opened.
  const finalBlocker = await detectBlocker(page);
  if (finalBlocker) blockedReason = finalBlocker;
  const finalContext = await chooseFormContext(page, platform);
  const nativeInvalid = await finalContext.locator("input:required,select:required,textarea:required,[aria-required='true']")
    .evaluateAll((els) => els.filter((el) => {
      const input = el as HTMLInputElement;
      return typeof input.checkValidity === "function" ? !input.checkValidity() : el.getAttribute("aria-invalid") === "true";
    }).length).catch(() => -1);
  if (nativeInvalid < 0) { blockedReason = "USER_INPUT"; message = "Required fields could not be verified."; }
  if (nativeInvalid > 0) unresolved.add(`${nativeInvalid} required form field(s) are still incomplete`);

  if (allFields.some(f => f.fieldType === "checkbox" && f.required && f.needsHuman)) {
    blockedReason = "USER_INPUT";
  }
  let readyToSubmit = blockedReason === null && unresolved.size === 0;
  const submitButton = await findButton(finalContext, SUBMIT_BUTTON);
  if (destinationChanged()) {
    blockedReason = "USER_INPUT";
    readyToSubmit = false;
    message = "The application moved to a different site. Review the destination.";
  }
  if (!submitButton) readyToSubmit = false;
  if (autoSubmit && readyToSubmit && submitButton) {
    // Do not silently affirm any mandatory legal/privacy/EEO declaration. Any visible required
    // checkbox is a manual gate, even if the checkbox is not labelled reliably.
    const requiredChecks = await finalContext.locator('input[type="checkbox"]:required:not(:checked)').count().catch(() => -1);
    const consentLike = allFields.some(f => f.needsHuman && f.required);
    if (requiredChecks !== 0 || consentLike) {
      blockedReason = "USER_INPUT";
      readyToSubmit = false;
      message = "A required consent or declaration needs your explicit action. No application was submitted.";
    } else {
      submitAttempted = true;
      try {
        submitConfirmed = await submitAndCheckReceipt(page, finalContext, submitButton);
        message = submitConfirmed
          ? "The employer portal displayed a submission confirmation."
          : "Submit was clicked, but no reliable confirmation was detected. Verify the employer portal before recording this as applied.";
      } catch {
        message = "The submit control could not be activated. The application remains unconfirmed.";
      }
    }
  }

  return {
    detectedFields: allFields,
    blockedReason,
    unresolvedRequiredFields: [...unresolved],
    pagesVisited,
    readyToSubmit,
    submitConfirmed,
    submitAttempted,
    message,
  };
}

async function fillCurrentPage(
  context: Page | Frame,
  resume: ResumeContext,
  jobContext: { title: string; company: string; description: string },
  attachment?: ResumeAttachment,
  coverLetterAttachment?: ResumeAttachment,
): Promise<DetectedField[]> {
  const fields: DetectedField[] = [];
  const inputs = await context.locator("input, textarea, select, [contenteditable='true'], [role='textbox'], [role='combobox'], button[aria-haspopup='listbox']").all();
  for (const input of inputs) {
    try {
      const field = await describeField(input);
      if (!field) continue;
      if (field.fieldType === "file") {
        const kind = classifyDocumentField(field.label);
        const document = kind === "coverLetter" ? coverLetterAttachment : kind === "resume" ? attachment : undefined;
        if (document) {
          const buffer = Buffer.from(document.base64, "base64");
          if (!buffer.length || buffer.length > (kind === "coverLetter" ? 1 : 8) * 1024 * 1024) throw new Error("Invalid document size");
          await input.setInputFiles({ name: document.fileName, mimeType: document.mimeType, buffer });
          const uploaded = await input.evaluate(el => (el as HTMLInputElement).files?.[0]?.name);
          if (uploaded !== document.fileName) throw new Error("Document attachment not confirmed");
          fields.push({ ...field, filledValue: document.fileName });
        } else {
          fields.push({ ...field, needsHuman: field.required, reason: "No supported document upload control or attachment supplied" });
        }
        continue;
      }
      if (field.fieldType === "checkbox") {
        const checked = await input.isChecked().catch(() => false);
        const human = HUMAN_CONFIRMATION_PATTERNS.some(p => p.test(field.label));
        fields.push({ ...field, filledValue: checked ? "checked" : null,
          needsHuman: !checked && (human || field.required),
          reason: !checked && human ? "Consent/declaration requires your action" : (!checked && field.required ? "Required checkbox needs your action" : undefined) });
        continue;
      }

      if(HUMAN_CONFIRMATION_PATTERNS.some(p=>p.test(field.label))){
        fields.push({...field,needsHuman:true,reason:"Personal declaration requires your review"});continue;
      }
      const value = tryDeterministicAnswer(field.label, resume) ?? await maybeGenerateOpenEnded(field.label, resume, jobContext);
      let filledValue: string | null = null;
      if (value && field.fieldType === "select") {
        const nativeSelect = await input.evaluate(el => el.tagName.toLowerCase() === "select").catch(() => false);
        if (nativeSelect) {
          const option = await matchSelectOption(input, value);
          if (option) { await input.selectOption(option); filledValue = value; }
        } else if (await chooseCustomSelectOption(context, input, value)) {
          filledValue = value;
        }
      } else if (value && field.fieldType === "radio") {
        const selected = await selectRadioChoice(context, input, value);
        if (selected) filledValue = value;
      } else if (value && field.fieldType !== "unknown") {
        await input.fill(value);
        filledValue = value;
      }
      const requiresHuman = field.required && !filledValue;
      fields.push({ ...field, filledValue, needsHuman: requiresHuman, reason: requiresHuman ? "Required value unavailable from profile or configured answer model; review manually" : undefined });
    } catch {
      const field = await describeField(input).catch(() => null);
      if (field) fields.push({ ...field, needsHuman: field.required, reason: "Could not safely fill this field" });
    }
  }
  return fields;
}

async function findButton(context: Page | Frame, pattern: RegExp): Promise<Locator | null> {
  const candidates = context.locator('button, input[type="submit"], input[type="button"], [role="button"]');
  const count = Math.min(await candidates.count(), 150);
  for (let i = 0; i < count; i++) {
    const candidate = candidates.nth(i);
    const text = ((await candidate.innerText().catch(() => "")) || (await candidate.getAttribute("value")) || (await candidate.getAttribute("aria-label")) || "").trim();
    if (pattern.test(text) && await candidate.isVisible().catch(() => false) && await candidate.isEnabled().catch(() => false)) return candidate;
  }
  return null;
}

async function matchSelectOption(input: Locator, answer: string): Promise<string | null> {
  const options = await input.locator("option").evaluateAll(items => items.map(o => ({
    value: (o as HTMLOptionElement).value, label: (o as HTMLOptionElement).label,
  })));
  const norm = (s: string) => s.trim().toLowerCase().replace(/[^a-z0-9]+/g, " ");
  const a = norm(answer);
  const exact = options.find(o => norm(o.value) === a || norm(o.label) === a);
  if (exact) return exact.value;
  const synonyms = a === "india" ? ["ind", "india"] : a === "yes" ? ["yes", "true"] : a === "no" ? ["no", "false"] : [];
  const match = options.find(o => synonyms.includes(norm(o.value)) || synonyms.includes(norm(o.label)));
  return match?.value ?? null;
}

async function selectRadioChoice(context: Page | Frame, input: Locator, answer: string): Promise<boolean> {
  const name = await input.getAttribute("name");
  if (!name) return false;
  const radios = context.locator(`input[type="radio"][name=${JSON.stringify(name)}]`);
  const wanted = answer.trim().toLowerCase();
  const count = await radios.count();
  for (let i = 0; i < count; i++) {
    const radio = radios.nth(i);
    const id = await radio.getAttribute("id");
    const label = id ? await context.locator(`label[for=${JSON.stringify(id)}]`).first().innerText().catch(() => "") : "";
    const value = (await radio.getAttribute("value")) ?? "";
    if ([label, value].some(v => v.trim().toLowerCase() === wanted)) { await radio.check(); return true; }
  }
  return false;
}

async function maybeGenerateOpenEnded(label: string, resume: ResumeContext, jobContext: { title: string; company: string; description: string }): Promise<string | null> {
  if (label.length < 15 || !/\?|describe|tell us|why|how would/i.test(label)) return null;
  try { return await generateOpenEndedAnswer(label, resume, jobContext); } catch { return null; }
}

async function describeField(input: Locator): Promise<DetectedField | null> {
  const tagName = await input.evaluate(el => el.tagName.toLowerCase());
  const type = await input.getAttribute("type");
  const required = await input.getAttribute("required") !== null || await input.getAttribute("aria-required") === "true";
  let fieldType: DetectedField["fieldType"] = "unknown";
  if (tagName === "textarea" || await input.getAttribute("contenteditable") === "true" || await input.getAttribute("role") === "textbox") fieldType = "textarea";
  else if (tagName === "select" || await input.getAttribute("role") === "combobox" ||
      await input.getAttribute("aria-haspopup") === "listbox") fieldType = "select";
  else if (type === "file") fieldType = "file";
  else if (type === "checkbox") fieldType = "checkbox";
  else if (type === "radio") fieldType = "radio";
  else if (tagName === "input") fieldType = "text";
  let label = await resolveLabel(input);
  if (!label && type === "file") {
    const name = await input.getAttribute("name") ?? "";
    const accept = await input.getAttribute("accept") ?? "";
    if (classifyDocumentField(name) === "coverLetter") label = "Cover letter upload";
    else if (/resume|curriculum|\bcv\b/i.test(name)) label = "Resume / CV upload";
    else if (/resume|curriculum|\bcv\b/i.test(accept)) label = "Resume / CV upload";
  }
  if (!label) return null;
  const selector = await input.evaluate(el => {
    const id = el.getAttribute("id");
    if (id) return `#${CSS.escape(id)}`;
    const name = el.getAttribute("name");
    return name ? `${el.tagName.toLowerCase()}[name=${JSON.stringify(name)}]` : el.tagName.toLowerCase();
  });
  return { selector, label, fieldType, filledValue: null, required };
}

async function resolveLabel(input: Locator): Promise<string | null> {
  const aria = await input.getAttribute("aria-label");
  if (aria) return aria.trim();
  const placeholder = await input.getAttribute("placeholder");
  if (placeholder) return placeholder.trim();
  return await input.evaluate(el => {
    const doc = el.ownerDocument;
    const id = el.getAttribute("id");
    if (id) {
      const label = doc.querySelector(`label[for="${CSS.escape(id)}"]`);
      if (label?.textContent?.trim()) return label.textContent.trim().slice(0, 200);
    }
    const wrapping = el.closest("label");
    if (wrapping?.textContent?.trim()) return wrapping.textContent.trim().slice(0, 200);
    const labelledBy = el.getAttribute("aria-labelledby");
    if (labelledBy) return labelledBy.split(/\s+/).map(labelId => doc.getElementById(labelId)?.textContent?.trim()).filter(Boolean).join(" ").slice(0, 200);
    let node = el.previousElementSibling;
    for (let i = 0; node && i < 3; i++, node = node.previousElementSibling) {
      const text = node.textContent?.trim();
      if (text && text.length > 2 && text.length < 200) return text;
    }
    const group = el.closest("fieldset,[role='group']");
    const legend = group?.querySelector("legend,[aria-label]");
    if (legend?.textContent?.trim()) return legend.textContent.trim().slice(0, 200);
    const name = el.getAttribute("name");
    if (name && name.length > 2) return name.replace(/[_-]+/g, " ").slice(0, 200);
    const title = el.getAttribute("title");
    if (title) return title.trim().slice(0, 200);
    return null;
  }).catch(() => null);
}

async function chooseCustomSelectOption(context: Page | Frame, control: Locator, answer: string): Promise<boolean> {
  const normalize = (value: string) => value.trim().toLowerCase().replace(/[^a-z0-9]+/g, " ");
  try {
    await control.click({ timeout: 2500 });
    const wanted = normalize(answer);
    const options = context.locator("[role='option'], [role='listbox'] [role='option'], li[role='option']");
    const count = Math.min(await options.count(), 100);
    for (let i = 0; i < count; i++) {
      const option = options.nth(i);
      const label = normalize(await option.innerText().catch(() => ""));
      if (label && (label === wanted || label.includes(wanted) || wanted.includes(label)) &&
          await option.isVisible().catch(() => false)) {
        await option.click({ timeout: 2500 });
        return true;
      }
    }
  } catch { return false; }
  return false;
}

async function chooseFormContext(page: Page, platform: AtsPlatform): Promise<Page | Frame> {
  const configured = PLATFORM_CONFIGS[platform].iframeSelector
    ? await resolveIframe(page, PLATFORM_CONFIGS[platform].iframeSelector!) : null;
  if (configured) return configured;
  let best: Page | Frame = page;
  let bestCount = await page.locator("input,textarea,select,[contenteditable='true'],[role='textbox'],[role='combobox'],button[aria-haspopup='listbox']").count().catch(() => 0);
  for (const frame of page.frames()) {
    if (frame === page.mainFrame()) continue;
    const count = await frame.locator("input,textarea,select,[contenteditable='true'],[role='textbox'],[role='combobox'],button[aria-haspopup='listbox']").count().catch(() => 0);
    if (count > bestCount) { best = frame; bestCount = count; }
  }
  return best;
}

async function detectBlocker(page: Page): Promise<"CAPTCHA" | "MFA" | null> {
  const contexts: (Page | Frame)[] = [page, ...page.frames().filter(frame => frame !== page.mainFrame())];
  for (const context of contexts) {
    for (const selector of CAPTCHA_SELECTORS) if (await context.locator(selector).count().catch(() => 0)) return "CAPTCHA";
    const bodyText = await context.locator("body").innerText().catch(() => "");
    if (MFA_TEXT_PATTERNS.some(pattern => pattern.test(bodyText))) return "MFA";
  }
  return null;
}

async function resolveIframe(page: Page, selector: string): Promise<Frame | null> {
  const handle = await page.locator(selector).first().elementHandle().catch(() => null);
  if (!handle) return null;
  return await handle.contentFrame();
}
