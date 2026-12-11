import type { AtsPlatform } from "../types.js";

export interface PlatformConfig {
  /** If the application form lives in an iframe (Greenhouse's embed pattern), the iframe selector. */
  iframeSelector?: string;
  /** Common submit-button selectors to try, in order, before falling back to text-matching "Submit". */
  submitButtonSelectors: string[];
  /** Known field name/id patterns -> semantic field, checked before generic label matching. */
  knownFieldSelectors: Record<string, string[]>;
  notes: string;
}

export const PLATFORM_CONFIGS: Record<AtsPlatform, PlatformConfig> = {
  greenhouse: {
    iframeSelector: 'iframe[src*="greenhouse.io"]',
    submitButtonSelectors: ['#submit_app', 'button[type="submit"]'],
    knownFieldSelectors: {
      firstName: ['#first_name', 'input[name*="first_name"]'],
      lastName: ['#last_name', 'input[name*="last_name"]'],
      email: ['#email', 'input[name*="email"]'],
      phone: ['#phone', 'input[name*="phone"]'],
      resume: ['#resume', 'input[type="file"][name*="resume"]'],
      linkedin: ['input[name*="urls[LinkedIn]"]'],
    },
    notes: "Greenhouse often embeds the form in an iframe from boards.greenhouse.io — handled explicitly.",
  },
  lever: {
    submitButtonSelectors: ['button[data-qa="btn-apply"]', 'button[type="submit"]'],
    knownFieldSelectors: {
      fullName: ['input[name="name"]'],
      email: ['input[name="email"]'],
      phone: ['input[name="phone"]'],
      resume: ['input[name="resume"]'],
      linkedin: ['input[name*="urls[LinkedIn]"]'],
    },
    notes: "Lever forms are usually on the main page (jobs.lever.co), no iframe.",
  },
  workday: {
    submitButtonSelectors: ['button[data-automation-id="bottom-navigation-next-button"]'],
    knownFieldSelectors: {
      // Workday auto-generates ids per tenant/version — these rarely hold reliably, so this
      // platform leans almost entirely on the generic label-based detector.
    },
    notes: "Workday is heavily customized per company and JS-rendered with unstable ids. " +
      "This is the least reliable platform here — expect to review/complete Workday forms " +
      "manually more often than the others. Not a gap we're hiding: Workday's own multi-tenant " +
      "architecture makes generic automation fundamentally harder than the other platforms.",
  },
  ashby: {
    submitButtonSelectors: ['button[type="submit"]'],
    knownFieldSelectors: {
      fullName: ['input[name="name"]'],
      email: ['input[name="email"]'],
      resume: ['input[type="file"]'],
    },
    notes: "Ashby forms use React-controlled inputs; fills dispatch input events, not just set value.",
  },
  smartrecruiters: {
    submitButtonSelectors: ['button[type="submit"]', 'button[name="submit"]'],
    knownFieldSelectors: {
      firstName: ['input[name="firstName"]'],
      lastName: ['input[name="lastName"]'],
      email: ['input[name="email"]'],
      phone: ['input[name="mobile"]'],
    },
    notes: "SmartRecruiters field names are fairly stable across tenants.",
  },
  unknown: {
    submitButtonSelectors: ['button[type="submit"]'],
    knownFieldSelectors: {},
    notes: "No platform-specific hints — relying entirely on generic label-based field detection.",
  },
};
