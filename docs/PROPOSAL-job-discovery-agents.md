# Job discovery agents (Apify, portals, startups) and Beast Mode automation

**Status: accepted** (every default in section 9). **Phases 1 and 2 are built and tested** - see the README for
what exists and what does not. Phases 3 to 7 follow. A further request, to apply *autonomously*, changes
decision 2 below and has its own proposal: [PROPOSAL-autonomous-apply.md](PROPOSAL-autonomous-apply.md).

## 1. What was asked

Scrape the internet, company career pages and job portals (Wellfound, Instahyre, Naukri, LinkedIn and
similar) and startups, using the user's own Apify API key; run it with multiple cooperating agents; and
"auto apply" by following the pipeline already designed. Also: fix bugs, keep frontend and backend
consistent.

## 2. Two things that change, stated plainly

**The scraping policy.** `JobSourceConnector`'s own comment records a deliberate decision: *"no scraping
of platforms whose ToS prohibits it (LinkedIn, Indeed, Glassdoor)"*, and the README tells users to paste
LinkedIn postings by hand. This proposal reverses that for named portals. That is the project owner's
call and this document does not argue against it, but it should be made knowingly:

| Risk | Reality | How the design limits it |
|---|---|---|
| Portal terms of service | LinkedIn and most job portals prohibit automated collection; Apify actors do it anyway and the legal position is contested | Scraping runs only through the **user's own Apify account and key**; each portal source needs an explicit per-source acknowledgement that is stored and audited; JobOS never uses the user's portal logins, cookies or sessions |
| Account bans | Automated *activity inside* a logged-in portal account is what gets accounts banned | Nothing logs into a portal. Public listing pages only |
| Cost | Apify bills the user's account per run or per result | Per-run item caps, per-source and per-day run limits, a test run of 5 items with a preview before a source can be enabled |
| Reliability | Actors break when portals change; their output shapes differ | Field mapping is configurable and previewed; failures are recorded per run, never silent |

**"Auto apply" (current product decision).** Beast Mode is a full automation pipeline, not just an
application-preparation tool. When the user explicitly enables auto-submit, allow-lists the employer
domain, stays within the daily cap, and the supported portal form has no CAPTCHA, MFA, required
consent/legal declaration or unresolved required answer, Copilot may submit and records success only
when the employer portal confirms receipt. Otherwise it creates/retains the prepared packet and asks
the user to complete the blocked step. Referral and follow-up emails have separate opt-in controls.
LinkedIn login/Easy Apply and bypassing anti-bot controls remain unsupported. See
`IMPLEMENTED_FEATURES.md` for the current operational rules.

## 3. Sources, in order of preference

| Tier | Source | Why | Cost / risk |
|---|---|---|---|
| 1 | Greenhouse, Lever, Ashby (exist) | public job-board APIs | free, permitted |
| 1 | **Company watchlist**: user adds a company or career-page URL, JobOS recognises the ATS from the URL pattern (`boards.greenhouse.io/<token>`, `jobs.lever.co/<token>`, `jobs.ashbyhq.com/<token>`) and feeds the existing connectors | this is how most startups publish jobs | free, permitted |
| 1 | **Hacker News "Who is hiring"** monthly threads via the public HN API | startup-heavy, no terms issue | free |
| 2 | **Apify actors**: Wellfound, Instahyre, Naukri, LinkedIn public listings, and generic career-page crawlers | no public API exists for these | user's Apify credits; ToS exposure above |

Apify actor ids are **entered by the user** from the Apify Store. I will not hard-code ids: they change,
I cannot verify them from here, and a wrong default would silently scrape the wrong thing.

## 4. Architecture

The existing connectors are global, synchronous and per board. Apify runs are per user (their key),
asynchronous and take minutes, so they get their own path instead of being forced into that interface.

```
schedule / "Find new jobs"
        │  discovery.run.requested  (RabbitMQ)
        ▼
 Discovery agent ──► starts the Apify run (POST /v2/acts/{actor}/runs, maxItems + cost cap)
        │  discovery.run.started
        ▼
 Poller agent ─────► GET /v2/actor-runs/{id} until SUCCEEDED / FAILED / TIMED-OUT, then pages the dataset
        │  discovery.items.fetched
        ▼
 Normaliser agent ─► map fields, clean HTML, canonicalise URL, drop expired, de-duplicate across portals
        │  (company + title + location fingerprint as well as source id)
        ▼
 existing: scoring ─► Beast Mode ─► tailored resume + tracked application ─► Copilot form automation
        ▼
 POLICY GATE: explicit permission + employer allowlist + daily cap + supported form safety checks
        ├─ all checks pass: submit, then require employer confirmation before marking APPLIED
        └─ blocked/unsupported: save prepared packet, notify user, and request manual completion
```

Each agent is an independent RabbitMQ consumer (the project already runs its cover-letter, interview
and follow-up agents this way), so they scale and fail independently. Per-user concurrency limits and
the cost caps apply at the first hop.

**Data.**
- `apify_credentials`: the user's token, encrypted with the same AES-GCM cipher as AI provider keys
  (additional authenticated data `user|APIFY`), last four characters kept for display.
- `discovery_sources`: user, label, kind, actor id, input JSON, optional field mapping, interval,
  enabled, portal acknowledgement time, last run status.
- `discovery_runs`: per run status, item counts, error text, Apify run id, estimated cost.
- `jobs.owner_user_id` (nullable): a job found through a user's own source is visible to and scored for
  that user only; null keeps today's global behaviour for the public ATS boards.

**Field mapping.** Actors name things differently (`title`/`jobTitle`/`positionName`, `companyName`/`company`,
`descriptionHtml`/`description`, `url`/`jobUrl`/`applyUrl`, ...). The importer auto-detects common
names, the user can override per source, and the 5-item test run shows the mapped result before
anything is saved.

## 5. Security

- The only host JobOS calls for this is `api.apify.com` (fixed). Users supply a token and an actor id,
  never a URL. Actor ids are validated (`[A-Za-z0-9._~-]`), input JSON is size-capped, redirects are never
  followed, responses are size-capped, and the token travels only in the `Authorization` header and is
  never logged or echoed. Same discipline as the AI provider adapters.
- Scraped URLs are stored as text and never fetched by the server (no SSRF surface); only `http(s)`
  links are kept.
- **Prompt injection.** Scraped job descriptions are untrusted text that flows into LLM prompts for
  scoring, resume tailoring and cover letters. A posting could contain "ignore previous instructions".
  Mitigation: descriptions are passed inside clearly delimited blocks with an instruction to treat them
  as data, the models are given no tools, and the existing no-fabrication checks on tailored output stay
  in force. This is mitigation, not elimination. Automation still follows the explicit permission,
  employer-domain, daily-cap and form-safety gates described above.
- Endpoints are authenticated, owner-scoped (another user's source is a 404), rate limited, and audited.

## 6. Frontend

A **Sources** page: connect Apify (key field with the same handling as AI provider keys), add a source
(actor id, input, mapping), run a 5-item preview, set the schedule, enable; a run history with status,
items, cost and errors; the company watchlist; and the existing Jobs page's "Find new jobs" button
(added now) triggers all enabled sources. Beast Mode can automatically process eligible jobs after
discovery; external submissions and email sends remain individually permissioned.

## 7. Delivery plan

| Phase | Content | What I can verify here |
|---|---|---|
| 1 | Apify credential, client and run lifecycle (start, poll, fetch) | against a local stand-in server, like the AI adapters — **not** against real Apify |
| 2 | Normaliser, field mapping, de-duplication, `owner_user_id` migration | fully, with unit tests |
| 3 | The three agents, queues, scheduling, concurrency and cost caps | the logic; not RabbitMQ itself |
| 4 | Company watchlist with ATS detection; Hacker News source | fully against stand-in servers |
| 5 | Sources UI | type-check, lint, build, server render; not a browser |
| 6 | Beast Mode automation wiring and notifications | the policy-gated logic; real portals still need live verification |
| 7 | Docs, smoke-script and contract-check extension | the checkers themselves |

Every phase ends with a verified zip, the contract check, and an honest list of what was not run.

## 8. Automation boundaries (current implementation)

Beast Mode supports full, opt-in automation on supported employer career portals. It may submit
when the user explicitly enables auto-submit, allow-lists the employer domain, stays within the
configured daily cap, and the application form can be completed without CAPTCHA, MFA, required
consent/legal declarations, or unresolved required answers. It also supports opt-in verified
referral sending and opt-in follow-up sending. See `IMPLEMENTED_FEATURES.md` for the operational
rules and current limits.

The following remain unsupported: logging into LinkedIn with the user's credentials/session,
LinkedIn Easy Apply, bypassing CAPTCHA/MFA/anti-bot checks, and server-side fetching of arbitrary
URLs found in scraped data.

## 9. Decisions (updated product decision)

1. Reverse the no-scraping policy for named portals, through the user's own Apify account, with a
   per-source acknowledgement? **Yes.**
2. "Auto apply" supports automatic submission on supported employer portals when the user
   explicitly enables the permission and all domain, daily-cap and form-safety checks pass? **Yes.**
3. Jobs found through a user's own sources are visible to that user only? **Yes** (`owner_user_id`).
4. Cost caps: **50 items per run, 6 runs per source per day, 5 enabled sources per user**, all
   configurable.
5. Include the free sources (company watchlist, Hacker News "Who is hiring")? **Yes.**
6. Actor ids are chosen by the user, not hard-coded by me? **Yes.**
