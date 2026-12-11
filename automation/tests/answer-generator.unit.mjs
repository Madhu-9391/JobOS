import test from "node:test";
import assert from "node:assert/strict";
import { generateOpenEndedAnswer, tryDeterministicAnswer } from "../dist/answerGenerator.js";

// Exercise the container worker unless a test explicitly opts into desktop routing.
delete process.env.JOBOS_DESKTOP_BROWSER;

const resume = {
  fullName: "Jordan Example",
  email: "jordan@example.test",
  rawText: "Java, Spring Boot and PostgreSQL experience.",
  skills: ["Java", "Spring Boot"],
};
const job = { title: "Java Developer", company: "Example Co", description: "Build backend APIs." };

test("deterministic answers use profile facts without an AI request", () => {
  assert.equal(tryDeterministicAnswer("First name", resume), "Jordan");
  assert.equal(tryDeterministicAnswer("Email address", resume), "jordan@example.test");
  assert.equal(tryDeterministicAnswer("LinkedIn URL", resume), "");
});

test("open-ended answer uses bounded Ollama generation settings", async () => {
  const originalFetch = globalThis.fetch;
  let request;
  globalThis.fetch = async (_url, options) => {
    request = options;
    return new Response(JSON.stringify({ message: { content: "I build reliable Java APIs using Spring Boot and PostgreSQL." } }), {
      status: 200, headers: { "content-type": "application/json" },
    });
  };
  try {
    const answer = await generateOpenEndedAnswer("Tell us about yourself", resume, job);
    assert.match(answer, /^I build reliable/);
    assert.ok(request.signal instanceof AbortSignal);
    assert.match(request.headers.Authorization, /^Bearer /);
    const body = JSON.parse(request.body);
    assert.equal(body.stream, false);
    assert.equal(body.options.num_predict, 180);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("empty AI output is reported as an actionable failure", async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async () => new Response(JSON.stringify({ message: { content: "  " } }), { status: 200 });
  try {
    await assert.rejects(
      generateOpenEndedAnswer("Why this role?", resume, job),
      /returned an empty answer/,
    );
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("AI timeouts are converted to a recoverable provider error", async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async () => { throw new DOMException("timed out", "TimeoutError"); };
  try {
    await assert.rejects(
      generateOpenEndedAnswer("Why this role?", resume, job),
      /timed out.*Ollama health/,
    );
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("desktop worker routes open questions through the local JobOS form-answer relay", async () => {
  const originalFetch = globalThis.fetch;
  process.env.JOBOS_DESKTOP_BROWSER = "chrome";
  process.env.JOBOS_FORM_ANSWER_URL = "http://127.0.0.1:31500/answer";
  process.env.AUTOMATION_API_TOKEN = "acceptance-form-answer";
  globalThis.fetch = async (url, options) => {
    assert.equal(url, process.env.JOBOS_FORM_ANSWER_URL);
    assert.equal(options.headers.Authorization, "Bearer acceptance-form-answer");
    assert.equal(options.redirect, "error");
    assert.equal(JSON.parse(options.body).question, "Why this role?");
    return new Response(JSON.stringify({ answer: "I build Java APIs." }), { status: 200 });
  };
  try {
    assert.equal(await generateOpenEndedAnswer("Why this role?", resume, job), "I build Java APIs.");
  } finally {
    globalThis.fetch = originalFetch;
    delete process.env.JOBOS_DESKTOP_BROWSER;
    delete process.env.JOBOS_FORM_ANSWER_URL;
    delete process.env.AUTOMATION_API_TOKEN;
  }
});
