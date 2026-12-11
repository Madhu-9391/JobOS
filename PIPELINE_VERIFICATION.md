# JobOS pipeline verification

## Saved target roles and Beast Mode quota verification

The Discovery page now saves a per-account list of target roles. PostgreSQL verified that an existing Junior Java Backend Developer posting qualifies for Java Developer while a JavaScript Developer posting does not. The checks covered preference persistence, isolation between accounts, clearing the list, catalog results, candidate selection, and releasing an already queued job after the user changes roles. ATS 50 remains the minimum. The worker regression also verified that a tailoring failure releases its job for retry without releasing a different worker's daily quota.

The full backend suite passed 416 tests with zero skips. The frontend production build passed. Edge tested selecting, saving, reloading, and clearing target roles against simulated API responses. Docker Desktop still reports that it cannot start. An integrated signed-in deployment test remains open.

## Catalog eligibility and referral delivery, November 27, 2026

The catalog applies a minimum stored ATS score of 50 before pagination, including requests for a lower minimum. The optional lower-score view was removed. The PostgreSQL fixture covered scores 49 and 50, private postings and expired jobs. Edge loaded the production frontend against a simulated API and verified that 50 appeared and 49 did not. Discovery regression fixtures covered sales jobs returned for Java Developer searches using job_titles, searchQuery and position. Title checks apply to recognized actor inputs during import. Historical scores and application records are preserved.

Gradle ran 415 tests with zero failures, errors or skips using a temporary PostgreSQL 17 instance. A separate database check applied the original referral schema and delivery-outcome migration and verified that only one of two simultaneous delivery claims succeeded. The frontend production build passed. No real applications or emails were sent. Docker Desktop reported that it could not start, so deployment and a signed-in run through the complete stack remain outstanding.

## Checks run on November 27, 2026

| Check | Evidence | Scope |
| --- | --- | --- |
| Backend suite | Gradle offline test report contained 400 tests, zero errors, failures, or skips after the artifact validation change | Includes resume fallback and read-back checks. The subsequent change to forward the desktop owner ID needs an integrated core API test. |
| Artifact acceptance | Regression tests used PDFBox and Apache POI to read actual document bytes | Missing PDF, corrupt PDF, missing resume content, and unrelated DOCX content were rejected. Content recovery does not measure visual layout or third-party ATS scores. |
| Automation worker | TypeScript build and 10 worker unit tests passed | Includes destination checks and form answer generation. |
| Local Edge | The desktop test opened Edge twice against a loopback portal with a temporary profile | The worker rejected a different account and retained a synthetic sign-in marker after restart. Real portal sign-in, application submission, and the connection from the containerized API require separate tests. |

## Open acceptance checks

The first fallback import now validates and imports one actor dataset in the backend. Regression tests verified that a valid dataset reaches scoring and a dataset with no usable records stops before import. Edge verified that the compiled Discovery page sends the validation flag. After the backend accepts the import, the Discovery page can close. Cloud build provisioning still requires the page to stay open until the import request is accepted.

The automatic application worker now prepares a Naukri or Wellfound profile before an authorized submission. An intercepted Wellfound fixture in Edge recorded the filename loaded by the application after profile refresh and confirmed the simulated submission. A second fixture withheld the upload receipt and observed zero submission attempts. A cross-origin starting destination stopped before profile modification. All ten worker unit tests passed. The tests used synthetic files and local responses. Live portal compatibility, deployment, and a full Beast Mode run through the core API remain outstanding.

Profile sync now attempts attachment on opening the selected portal. The production frontend build and ten worker unit tests passed. A local Edge test used intercepted Naukri and Wellfound pages to check the exact selected file, hidden labeled controls, a new upload receipt, an already-visible receipt, ambiguous controls, and a redirect to another host. Production portal behavior and automatic continuation into a specific application remain unverified.

The backend suite passed 410 tests with the PostgreSQL eligibility test enabled. The test ran the production catalog and Beast Mode selection queries in an isolated PostgreSQL 17 schema. Fixtures covered ATS 49 and 50, private postings, an expired deadline, an existing submission, a prior submission attempt and an eligible prepared application. Separate tests verified that starting Beast Mode runs configured public connectors and scores visible jobs before queue selection. Apify imports still use their discovery scheduler. A signed-in run through a portal and email sandbox remains outstanding.

The backend suite passed 407 tests after the tailoring comparison change. The regression covers a job with an embedding and a master resume whose embedding cannot be restored. Both drafts and the master were scored with identical criteria, and the original content was selected when the drafts scored lower. Live deployment and signed-in verification remain pending.

After the rescoring and master-resume embedding changes, the backend suite passed 406 tests with zero failures, errors, or skips. The production frontend build passed. Service regressions covered refreshing a previous score after a resume replacement, preserving an applied match and its run ID, and reusing a restored embedding. The configured local Ollama endpoint returned 768 dimensions for a synthetic job title. A signed-in rescore and post-deployment score distribution still need verification.

The flagship backend suite passed 403 tests after the ATS floor and source-title changes, including three discovery-title regressions. The Windows Gradle test worker required a temporary checkout at an ASCII-only path. The local Edge receipt test also passed stale-confirmation, duplicate-click, and delayed iframe confirmation cases. Explicit source title filters apply during preview and import. Comma-separated role searches and role slugs are supported. Existing imported records and searches containing only skill keywords still rely on catalog scoring.

With a target title entered, an empty Apify Store search now provisions or reuses a private Greenhouse actor, previews a discovery source and requests import. A local HTTP test covered actor creation, build submission and successful build reuse. Edge verified the search-to-import flow using simulated API responses. The bundled actor ran locally with the Apify SDK and returned two recent matching jobs with descriptions and application URLs from public Greenhouse data. Cloud actor creation and deployment in the user's Apify account still require verification.

The remaining pipeline checks include a full sandbox Beast Mode run from discovery through submission and email delivery, pause/resume and recovery, live settings propagation, document downloads through object storage, and verification of all UI actions and providers. This register covers the checks above and will need expansion for the system-wide feature inventory.
