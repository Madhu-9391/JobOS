# Runtime integration remediation

Base: JobOS-durable-workflow-increment.zip. This is a source patch, not runtime certification.

* Copilot retrieves a complete cover letter scoped to the existing application, job and user. It transmits the PDF through the existing authenticated local/cloud browser request, preserving it in the session for refills. The document classifier separates resume and cover letter inputs and refuses ambiguous labels; upload checks verify the local FileList, not employer acceptance. Letter size is limited to 1 MiB, resume to 8 MiB; worker body limit is 14 MiB to stay within existing relay bounds. Unsupported forms still need review.
* Release gate explicitly installs Chromium and Chrome, and uses Xvfb for the headed Chrome persistence test. CI installs Xvfb and xauth. This setup is unverified on a clean CI runner.
* V46 adds PARTIALLY_COMPLETED to the database constraint, Java enum and frontend API union. Mixed errors and recorded progress use a distinct notification. Historical runs are not reclassified.
* Added document classification unit test, browser fixture test (missing letter blocks, separate files, synthetic confirmation), and Java partial-completion regression. The existing preparation integration is unchanged; it does not prove live discovery or employer submission.

Executed: new standalone TS document classifier compilation and unit test (1/1); Python regression suite (12/12); static and contract checks (0 errors); Compose structural validation; shell and new E2E syntax checks. See verification/runtime-integration-*.txt.

Blocked: release-check stopped at Missing docker. Gradle unavailable; npm registry DNS lookup failed. Full Java/TS builds, Java regression, actual browser fixture, database migration, full live workflow and external providers are unverified. No real submissions made. Durable stage-by-stage resumption remains unfinished. No production release evidence generated.

On disposable Linux install Docker, Compose, Node 22, Python/PyYAML, Xvfb and xauth; run make release-check. Resolve actual failures before approving release. Do not point these integration tests at production.
