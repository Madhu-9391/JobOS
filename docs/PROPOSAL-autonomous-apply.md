# Historical proposal: autonomous applying

**Status: partially implemented; this is not the current source of truth.** Beast Mode now supports full opt-in automation on supported employer portals, plus opt-in referral and follow-up sending. See `IMPLEMENTED_FEATURES.md` and `README.md` for current behavior. This file is retained as design history; historical statements below may be stale.


## 1. What was asked

JobOS should take over applying and do it automatically: find jobs for your target roles *and related
roles*; read recruiters' LinkedIn posts, analyse the job description, tailor your resume, and email it —
attached, as a cold email — to the address in the post; and apply on LinkedIn. And: "if not, what do we need?"

## 2. The honest answer, piece by piece

| Piece | Verdict | Why |
|---|---|---|
| Search your roles **and related roles** | **Yes** | An LLM proposes related titles, you edit and approve the list, and they feed the discovery sources. Low risk. |
| Analyse a job description and tailor the resume | **Yes — exists** | Scoring and tailoring are built. They need hardening before they run unattended (section 5). |
| Email a tailored resume to the address in a recruiter post | **Yes, but gated** | Feasible, with three missing parts (section 4) and one serious risk: **fake recruiter posts that exist to harvest resumes**. |
| Find recruiters' LinkedIn *posts* | **Doubtful** | LinkedIn post search needs a logged-in account. Public-only Apify actors may exist but I cannot verify any, and the ones that work use your session cookie — which JobOS refuses to accept by design. |
| **Apply on LinkedIn** (Easy Apply, automated) | **No** | LinkedIn's terms prohibit bots, it detects and restricts accounts, and it needs your login — which we promised never to use. The cost lands on your LinkedIn profile, the thing you cannot easily replace. |
| Submit forms on company career pages (Greenhouse, Lever, Ashby) | **Yes, narrowly** | Feasible for standard forms. CAPTCHAs are where it must stop, and unusual questions must be parked for you. |

What you can have instead of LinkedIn Easy Apply: JobOS finds LinkedIn *listings* (public, via your Apify
account), follows them to the employer's own application link, and applies *there*. For a job that only
offers Easy Apply, you get the tailored resume and prepared answers ready, and you press the buttons.

## 3. Why not simply "fully automatic, everything"

- **Scam posts.** On LinkedIn, "send your resume to xyz@gmail.com" is also how resume-harvesting scams
  work. A resume carries your name, phone, address, email and work history. Auto-sending to whatever
  address a post contains means eventually sending it to a scammer, with nobody having looked.
- **Cost of a bad application.** Many employers allow one application per role or per six to twelve
  months. A wrong or generic one early can block a good one later. Volume tends to lower results.
- **Claims made in your name.** Forms ask about work authorisation, notice period, salary expectations,
  relocation. A wrong answer sent unattended is a misstatement under your name.
- **CAPTCHAs** exist to separate people from automation. The Copilot already stops at them on purpose.
- **Email reputation.** Bursts of cold email with attachments from a personal mailbox get filtered, and
  can get the mailbox limited — affecting every other email you rely on.

None of these is a reason to do nothing. They are the reasons for **controls**.

## 4. Historical implementation gaps from the original proposal

| Missing | Detail |
|---|---|
| **Sending email as you** | The only mail JobOS sends is its own system mail (verification, password reset) via a local test server. Referral emails are saved as drafts and never sent. |
| **A resume file to attach** | PDFBox and POI are used only to *read* uploaded resumes. Nothing renders a tailored resume to PDF or Word. |
| **A way to decide "safe to send"** | No policy layer, no approval queue, no caps, no audit of automatic actions, no kill switch. |
| **Reading a post** | Posts are free text: no title, company or structured email. They need an extractor that returns role, company, address and a confidence, plus scam checks. |

## 5. Prerequisites before *any* unattended step

1. **Prompt-injection hardening.** A job description or post is untrusted text that flows into LLM prompts
   (seven of them today). Wrap it as delimited data, give the model no tools, and validate output. This was
   already planned for phase 6 and becomes mandatory.
2. **A resume renderer**: tailored resume to an ATS-safe PDF, deterministic, checked so it cannot contain
   anything not in your master resume.
3. **An answer bank**: the standard form questions, answered once by you, in your words. Anything
   not in the bank is parked for you.
4. **A policy engine and audit log**: every automatic action is decided by explicit rules, recorded with the
   reasons, and reversible where possible.

## 6. The autonomy ladder

You choose the level, per channel (email, career-page forms). The default is level 1.

| Level | What happens | Guardrails |
|---|---|---|
| **0** | Prepare and notify (what exists) | — |
| **1** | **Approve in bulk.** A daily digest of prepared applications; one click sends the ones you approve | Nothing leaves without a click, but a click is one second per application, not ten minutes |
| **2** | **Auto-send within rules.** An application goes automatically only if every rule holds | match score at or above your threshold; role in your approved list; the email domain **matches the company's own domain** (never a free-mail address); first contact with a domain is held for approval; daily cap; one application per company per 90 days; a **15-minute undo window**; kill switch |
| **3** | **Auto-submit career-page forms** | Greenhouse, Lever and Ashby only; every required question answered from your answer bank; **no CAPTCHA**; a screenshot kept; anything unusual parks the application for you |
| never | LinkedIn automation with your login; sending to unverified addresses without approval; answers you did not write | — |

Suggested defaults: 10 emails and 15 form submissions a day, minimum match 70, one application per
company per 90 days. All yours to change.

## 7. What we need — and the decisions

**From you (inputs):** target roles and seniority; locations and remote preference; roles or keywords to
exclude; companies to exclude; your minimum match score; daily caps; your standard answers (work
authorisation, notice period, relocation, links); and which mailbox sends.

**Build, in order** (each verified like the rest, with the unverifiable parts named):

| Step | Content | Size |
|---|---|---|
| A | Prompt-injection hardening; resume renderer; approval queue and digest | large |
| B | Outbound email as you; level 1 (approve in bulk); address checks | medium |
| C | Related-role expansion with your approval | small |
| D | Policy engine, caps, undo window, kill switch, audit; level 2 | large |
| E | Career-page form submitter with answer bank; level 3 | large |
| F | Recruiter-post source and extractor, **only if** a public-only actor proves viable | medium, uncertain |

**Outside accounts:** an Apify account (you have the key); a sending mailbox. For a self-hosted personal
tool the simplest is SMTP with an app password from your own mail account, stored encrypted like your other
keys. Gmail OAuth with send-only access is cleaner but, I believe, its tokens expire after a week while the
Google app is in testing mode — worth checking before choosing it.

**Decisions, defaults in bold:**

1. Keep LinkedIn off-limits for logins and automation, and use LinkedIn *listings* via your Apify account? **Yes.**
2. Default autonomy is **level 1**; level 2 only for verified company domains, with an undo window? **Yes.**
3. Never auto-send to a free-mail address or an unverified domain, whatever the level? **Yes.**
4. Sending mailbox: **SMTP with an app password first**; Gmail OAuth later?
5. Career-page auto-submit limited to Greenhouse, Lever, Ashby; stop at any CAPTCHA? **Yes.**
6. The caps above? **Yes.**
7. Related roles are shown to you for approval before they are used? **Yes.**

## 8. Verification boundaries

This source snapshot cannot prove a third-party ATS will accept a submission or SMTP will deliver an email.
Real portal and mail-provider behavior must be verified with configured accounts. Beast Mode does not
bypass CAPTCHA, MFA, consent/legal declarations or anti-bot checks, and does not automate LinkedIn login
or Easy Apply. Current implementation and limitations are recorded in `IMPLEMENTED_FEATURES.md`.
