import test from "node:test";
import assert from "node:assert/strict";
import { tokenMatches, validateModelChatRequest } from "../dist/modelProxyPolicy.js";

const valid = {
  model: "llama3.1:8b",
  stream: false,
  options: { temperature: 0.2, num_predict: 180 },
  messages: [
    { role: "system", content: "Use only supplied facts." },
    { role: "user", content: "Tell me about yourself." },
  ],
};

test("model proxy compares bearer tokens safely and rejects mismatches", () => {
  assert.equal(tokenMatches("a".repeat(40), "a".repeat(40)), true);
  assert.equal(tokenMatches("a".repeat(39), "a".repeat(40)), false);
  assert.equal(tokenMatches("b".repeat(40), "a".repeat(40)), false);
});

test("model proxy accepts only bounded chat payloads", () => {
  assert.deepEqual(validateModelChatRequest(valid, "llama3.1:8b"), valid);
  assert.equal(validateModelChatRequest({ ...valid, stream: true }, "llama3.1:8b"), null);
  assert.equal(validateModelChatRequest({ ...valid, model: "../../etc/passwd" }, "llama3.1:8b"), null);
  assert.equal(validateModelChatRequest({ ...valid, messages: [{ role: "user", content: "x" }] }, "llama3.1:8b"), null);
  assert.equal(validateModelChatRequest({ ...valid, options: { num_predict: 100000 } }, "llama3.1:8b"), null);
  assert.equal(validateModelChatRequest({ ...valid, messages: [{ role: "system", content: "x".repeat(10001) }, valid.messages[1]] }, "llama3.1:8b"), null);
});

test("model proxy rejects any model other than the configured local model", () => {
  assert.equal(validateModelChatRequest({ ...valid, model: "another-model:latest" }, "llama3.1:8b"), null);
});
