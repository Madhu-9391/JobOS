import type { Frame, Locator, Page } from "playwright";

const attempted = new WeakSet<Page>();
const receipt = /^(?:your application (?:has been|was) (?:successfully )?(?:submitted|received)|application (?:submitted|received)(?: successfully)?|thank you for applying|we(?:['’]ve| have) received your application|you (?:have )?successfully applied)(?:[.!]|$| (?:to|for)\b)/i;

export function submissionAttempted(page: Page): boolean {
  return attempted.has(page);
}

async function readReceipts(scope: Page | Frame): Promise<Set<string>> {
  const body = await scope.locator("body").innerText({ timeout: 1000 });
  const matches = body.split(/\r?\n/).map(line => receipt.exec(line.trim().toLowerCase())?.[0]);
  return new Set(matches.filter((match): match is string => match !== undefined)
    .map(match => match.replace(/[.!]$/, "").trim()));
}

export async function submitAndCheckReceipt(page: Page, scope: Page | Frame, button: Locator): Promise<boolean> {
  const scopes = scope === page || scope === page.mainFrame() ? [page] : [scope, page];
  const before = new Set((await Promise.all(scopes.map(readReceipts))).flatMap(lines => [...lines]));
  if (attempted.has(page)) throw new Error("This session already attempted submission");
  attempted.add(page);
  await button.click({ timeout: 8000 });
  const deadline = Date.now() + 5000;
  do {
    for (const frame of scopes) {
      const current = await readReceipts(frame).catch(() => new Set<string>());
      if ([...current].some(line => !before.has(line))) return true;
    }
    await page.waitForTimeout(200);
  } while (Date.now() < deadline);
  return false;
}
