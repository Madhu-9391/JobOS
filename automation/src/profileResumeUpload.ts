import type { Page } from "playwright";

export type ProfilePlatform = "naukri" | "wellfound";
type ResumeFile = { fileName: string; mimeType: string; base64: string };

export function onProfilePlatform(url: string, platform: ProfilePlatform): boolean {
  const { protocol, hostname } = new URL(url);
  const domain = platform + ".com";
  return protocol === "https:" && (hostname === domain || hostname.endsWith("." + domain));
}

export async function attachProfileResume(page: Page, platform: ProfilePlatform, file: ResumeFile) {
  if (file.mimeType !== "application/pdf") throw new Error("A tailored PDF is required.");
  if (!onProfilePlatform(page.url(), platform)) throw new Error("Open the selected platform before attaching a resume.");
  const inputs = await page.locator('input[type="file"]').elementHandles();
  const candidates = [];
  for (const input of inputs) {
    const matches = await input.evaluate((node, domain) => {
      const location = node.ownerDocument?.location;
      if (location?.protocol !== "https:" || !(location.hostname === domain || location.hostname.endsWith("." + domain))) return false;
      const field = node as HTMLInputElement;
      const labels = Array.from(field.labels ?? [], label => label.textContent).join(" ");
      return !field.disabled && /resume|résumé|curriculum vitae|\bcv\b/i.test(
        [field.id, field.name, field.getAttribute("aria-label"), labels].join(" ").replace(/[_-]/g, " ")
      );
    }, platform + ".com");
    if (matches) candidates.push(input);
  }
  if (candidates.length !== 1) throw new Error("A unique resume upload control is required.");
  const receipt = page.getByText(/(?:resume|résumé|\bcv\b)\s+(?:has been\s+)?(?:successfully\s+(?:uploaded|updated|saved)|(?:uploaded|updated|saved)\s+successfully)/i);
  const visibleReceipt = receipt.filter({ visible: true });
  const alreadyVisible = await visibleReceipt.count() > 0;
  // The handle belongs to the inspected document. A navigation cannot retarget it to another site's control.
  await candidates[0].setInputFiles({ name: file.fileName, mimeType: file.mimeType, buffer: Buffer.from(file.base64, "base64") });
  if (alreadyVisible) return false;
  const confirmed = await visibleReceipt.first().waitFor({ state: "visible", timeout: 4000 }).then(() => true, () => false);
  return confirmed && onProfilePlatform(page.url(), platform);
}

const preparedApplications = new WeakMap<Page, { file: ResumeFile; platform: ProfilePlatform }>();

export async function preparePortalResume(page: Page, file: ResumeFile | undefined,
                                         checkBlocker: (tab: Page) => Promise<string | null>): Promise<string | null> {
  const platform = (["naukri", "wellfound"] as const).find(site => onProfilePlatform(page.url(), site));
  if (!platform) return null;
  if (!file) return "A tailored resume is required before this portal application can continue.";
  const prepared = preparedApplications.get(page);
  if (prepared?.file === file && prepared.platform === platform) return null;
  if (await checkBlocker(page)) return "Complete the verification step in the application tab.";

  // Use only the signed-in candidate's own resume/profile navigation.
  const links = await page.getByRole("link", { name: /^(my (?:profile|resume)|edit (?:my )?profile|manage resume)$/i })
    .evaluateAll(nodes => nodes.map(node => (node as HTMLAnchorElement).href));
  const destinations = [...new Set(links.filter(url => url.startsWith("https://") && onProfilePlatform(url, platform)))];
  const destination = destinations.length === 1 ? destinations[0]
    : platform === "naukri" ? "https://www.naukri.com/mnjuser/profile" : null;
  if (!destination) return "Open your candidate profile and verify the tailored resume before submitting.";

  const applicationUrl = page.url();
  const profile = await page.context().newPage();
  try {
    await profile.goto(destination, { waitUntil: "domcontentloaded", timeout: 30000 });
    if (await checkBlocker(profile)) return "Profile verification is required. Open Profile Sync to complete it.";
    if (!(await attachProfileResume(profile, platform, file))) return "Profile upload confirmation is pending. Review the saved resume in Profile Sync.";
    await page.reload({ waitUntil: "domcontentloaded" });
    if (page.url() !== applicationUrl) return "The application destination changed after profile sync. Review the application.";
    preparedApplications.set(page, { file, platform });
    return null;
  } catch {
    return "The portal profile resume could not be verified. Review the resume in Profile Sync.";
  } finally {
    await profile.close();
  }
}
