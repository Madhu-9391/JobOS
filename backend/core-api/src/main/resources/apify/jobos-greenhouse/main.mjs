import { Actor } from "apify";
import { convert } from "html-to-text";
import he from "he";

await Actor.main(async () => {
  const input = await Actor.getInput();
  const words = value => value.toLowerCase().replace(/fullstack/g, "full stack").match(/[\p{L}\p{N}+#]+/gu) ?? [];
  if (!Array.isArray(input?.jobTitles) || !input.jobTitles.length || input.jobTitles.length > 20
      || !input.jobTitles.every(title => typeof title === "string" && title.length <= 100 && words(title).length)) {
    throw new Error("Supply 1 to 20 nonempty job titles.");
  }
  if (!Array.isArray(input.boards) || !input.boards.length || input.boards.length > 20
      || !input.boards.every(board => typeof board === "string" && /^[a-z0-9_-]{1,80}$/i.test(board))) {
    throw new Error("Supply 1 to 20 public Greenhouse board tokens.");
  }
  const targets = input.jobTitles.map(words);
  const limit = input.maxItems ?? 100;
  if (!Number.isInteger(limit) || limit < 1 || limit > 500) throw new Error("maxItems must be between 1 and 500.");
  let count = 0;
  const cutoff = Date.now() - 45 * 24 * 60 * 60 * 1000;
  for (const board of new Set(input.boards)) {
    const endpoint = `https://boards-api.greenhouse.io/v1/boards/${board}/jobs`;
    const response = await fetch(endpoint, { signal: AbortSignal.timeout(30000) });
    if (!response.ok) throw new Error(`Greenhouse board ${board} returned HTTP ${response.status}.`);
    const { jobs } = await response.json();
    if (!Array.isArray(jobs)) throw new Error("Invalid Greenhouse response.");
    jobs.sort((a, b) => (Date.parse(b.first_published) || 0) - (Date.parse(a.first_published) || 0));
    for (const job of jobs) {
      if (Date.parse(job.first_published) < cutoff) continue;
      const titleWords = new Set(words(job.title));
      if (!targets.some(target => target.every(word => titleWords.has(word)))) continue;
      if (!Number.isSafeInteger(job.id)) throw new Error("Invalid Greenhouse job identifier.");
      const detail = await fetch(`${endpoint}/${job.id}`, { signal: AbortSignal.timeout(30000) });
      if (detail.status === 404) continue;
      if (!detail.ok) throw new Error(`Greenhouse job details returned HTTP ${detail.status}.`);
      const posting = await detail.json();
      await Actor.pushData({ id: `${board}-${job.id}`, title: job.title, company: posting.company_name || board,
        location: job.location?.name, description: convert(he.decode(posting.content || ""), { wordwrap: false }),
        applyUrl: job.absolute_url, postedAt: job.first_published ?? null });
      if (++count >= limit) return;
    }
  }
});
