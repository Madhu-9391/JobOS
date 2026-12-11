# JobOS implementation status

## December 8, 2026

### LinkedIn job applications

Jobs includes LinkedIn search links for saved target roles and an import form for a posting URL, employer, title, and description. JobOS normalizes direct posting links, stores one posting per account and LinkedIn job ID, queues the existing ATS scoring process, and opens the tailored resume workspace. LinkedIn applications enter the tracker as Prepared. The user submits on LinkedIn and confirms submission in Applications. LinkedIn URLs are routed to the user handoff instead of Copilot or automatic submission.

The backend tests and both production images passed. The signed-in Chromium regression on the isolated Compose project verified the target-role link, concurrent duplicate imports, the Copilot handoff, and the Prepared to Applied transition after user confirmation. PostgreSQL recorded one posting and no automatic submission attempt. The regression uses a synthetic posting and blocks requests to LinkedIn.

Regression: `automation/tests/linkedin-handoff-runtime.e2e.mjs`.

### Company watchlist

The Discovery page includes a company watchlist. A user can save a careers URL, attach a Greenhouse, Lever, or Ashby board, set the check interval, request a refresh, and pause or resume collection. V54 stores the watchlist and the timestamps for last verification and closure. Successful full snapshots update existing jobs in place and can close or reopen them. Failed, malformed, and incomplete snapshots leave previous listings intact. Closed postings are excluded from the Jobs catalog and automated candidate selection.

The backend tests and both production images passed. Flyway upgraded the isolated database from V53 to V54. The signed-in Chromium regression followed a Greenhouse company through Discovery, verified scheduled imports from all three connectors, and checked account isolation and pause. It updated a posting in place, preserved it through a simulated HTTP 503, closed it after a complete empty snapshot, and reopened the original record when it returned. The Jobs catalog hid the closed posting.

The regression is automation/tests/company-watch-runtime.e2e.mjs. It uses the documented jobos-v52-qa test project and ports. Run automation/tests/fixtures/company-boards.mjs on port 3492 on the test network and set the operator-only GREENHOUSE, LEVER, and ASHBY base URL overrides under jobos.ingestion to the fixture paths /greenhouse, /lever, and /ashby. The company-watch poll interval can be reduced in the test environment.

Employer-hosted pages without a known board URL require a board link. Automatic link discovery from arbitrary pages, additional ATS providers, and cross-source requisition reconciliation remain open.

## December 7, 2026

The active source is the runtime integration remediation project. Discovery and Beast Mode are the first integration phase. The scheduler and Beast Mode share source locking and interval checks. A run stores import IDs and waits for scoring before selecting candidates. V52 restores DISCOVERING alongside PARTIALLY_COMPLETED. The backend Gradle 8.9 tests and bootable JAR build passed. The rebuilt backend and frontend images started on a separate Compose project. Flyway applied all 52 migrations to fresh PostgreSQL, and the API connected to RabbitMQ. The fixture stack used existing automation images, a local Apify HTTP fixture, and MailHog.

A signed-in Chromium run registered a synthetic account, connected the fixture credential, previewed and enabled two due sources, and clicked Start Beast Mode. The browser showed DISCOVERING while both imports were active. A second Start returned the same run. PostgreSQL recorded one imported and scored Java posting, excluded the Sales Manager posting, and recorded zero applications. The failed source did not prevent the successful source from importing. The run history displayed the failed source and the final FAILED state because no jobs qualified for automated processing. The fixture used preliminary ATS scoring.

The focused UI test passed in Edge using simulated API responses. The signed-in regression and Apify fixture are under automation/tests. For the runtime regression, use a dedicated jobos-v52-qa Compose project, a frontend on localhost:25452, an API on 127.0.0.1:28452, separate database volumes, no live SMTP or provider credentials, and JOBOS_DISCOVERY_APIFY_BASE_URL pointing at the fixture container on port 3490. Set JOBOS_TEST_COMPOSE_FILE, JOBOS_TEST_PROJECT, JOBOS_FRONTEND_URL and JOBOS_PUBLIC_BASE_URL for the test. The fixture listens on its container network and uses example.com application URLs. Auto-submit stays disabled.

The frontend production lockfile now uses websocket-driver 0.8.3 and its required websocket-extensions 0.3.0. The production dependency scan returned zero advisories after this change. The frontend image built successfully from the patched lockfile. The full npm scan still reported development-dependency advisories.

Migration V53 adds a durable next-action timestamp to each discovery run. The worker commits the start before calling Apify and records the returned actor ID before processing results. Imports and their counters commit together. Pending scoring can resume by itself. Gradle 8.9 passed the backend suite and built the API image. Flyway upgraded the existing isolated PostgreSQL database from V52 to V53 and validated the migration history. A signed-in Chromium test held two synthetic Apify imports open, waited until both provider IDs were saved, killed only the isolated API and restarted it. JobOS resumed the stored runs. The fixture recorded exactly four actor starts across two previews and two imports, including zero replacement launches. The successful source imported and scored one relevant Java posting. The failed source remained visible in history. The synthetic account had exhausted its queue quota, so no applications were created.

New jobs receive a preliminary ATS score first. Beast Mode eligibility requires contextual scoring, and the background refiner currently handles one job per user per tick. A newly discovered opportunity can therefore appear in the catalog while still awaiting automated application eligibility. The Beast Mode queue now prioritizes existing contextual matches and can use remaining daily slots to assess preliminary matches that meet the catalog floor of 50. The worker checks the current claim and target role before scoring. The final contextual threshold still controls tailoring, and the separate tailored-resume threshold still controls application preparation. The backend tests and image build passed. In the signed-in runtime test, a fresh Java posting received a preliminary score of 60, entered the RabbitMQ queue within a one-job cap, and received a contextual score below 50 from a deterministic local model fixture. PostgreSQL recorded the full assessment and the workflow checkpoint. Beast Mode finished with zero applications and no tailoring or browser dispatch event.

To repeat the restart check, use the V53 backend with the existing isolated discovery fixture and set JOBOS_TEST_RESTART_DISCOVERY=1 before running beast-discovery-runtime.e2e.mjs. To repeat the contextual ATS check, install the contextual backend build in the same test project, add the Ollama fixture from automation/tests/fixtures/ollama-ats.mjs on the private test network, set OLLAMA_BASE_URL to its container address on port 3491, and run beast-contextual-ats-runtime.e2e.mjs. Both scripts are restricted to the documented QA project and loopback ports.

| Area | Remaining acceptance work |
| --- | --- |
| Discovery and Apify | Verify incremental collection, account budgets, webhooks and repair/version controls. |
| Company registry and eligibility | Verify official feed coverage, source provenance, lifecycle, preference and hard eligibility gates. |
| Resume and AI | Verify model routing, truthful tailoring and exported document read-back in the active stack. |
| Applications and referrals | Verify local browser checkpoints, duplicate prevention, confirmation, contact verification and follow-ups on fixtures. |
| Inbox and analytics | Verify message association, stage transitions, interview preparation, costs and opportunity explanations. |
| Deployment | Run the backend, frontend, migration, queue and browser checks against isolated data. |
