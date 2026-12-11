export const CONTROLLED_FIXTURE_HOST = "fixture.jobos.test";

export function isControlledFixtureUrl(raw: string): boolean {
  if (process.env.JOBOS_AUTOMATION_FIXTURE !== "true") return false;
  try {
    return new URL(raw).hostname.toLowerCase() === CONTROLLED_FIXTURE_HOST;
  } catch {
    return false;
  }
}

export const CONTROLLED_FIXTURE_HTML = `<!doctype html>
<html lang="en">
<head><meta charset="utf-8"><title>Controlled Job Application</title></head>
<body>
  <main>
    <h1>Controlled Application Form</h1>
    <form id="application-form">
      <label for="fullName">Full name</label>
      <input id="fullName" name="fullName" autocomplete="name" required />

      <label for="email">Email</label>
      <input id="email" name="email" type="email" autocomplete="email" required />

      <label for="phone">Phone</label>
      <input id="phone" name="phone" autocomplete="tel" />

      <label for="coverLetter">Cover letter</label>
      <textarea id="coverLetter" name="coverLetter" rows="6"></textarea>

      <button type="button" id="next-step">Next</button>
      <button type="submit" id="submit-application">Submit application</button>
    </form>
    <section id="review-step" hidden>
      <h2>Review</h2>
      <p>Controlled fixture review step.</p>
    </section>
  </main>
  <script>
    document.getElementById("next-step").addEventListener("click", function () {
      document.getElementById("review-step").hidden = false;
    });
  </script>
</body>
</html>`;
