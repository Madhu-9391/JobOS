import express from "express";
import { tokenMatches, validateModelChatRequest } from "./modelProxyPolicy.js";

const token = process.env.MODEL_PROXY_TOKEN;
if (!token || token.length < 32 || (process.env.JOBOS_PRODUCTION_MODE === "true" && token === "jobos-local-model-proxy-token-change-before-production")) {
  throw new Error("MODEL_PROXY_TOKEN must be a unique secret of at least 32 characters");
}
const upstream = "http://ollama:11434/api/chat";
const allowedModel = process.env.OLLAMA_CHAT_MODEL ?? "llama3.1:8b";
const timeoutMs = Math.max(1_000, Math.min(Number.parseInt(process.env.MODEL_PROXY_TIMEOUT_MS ?? "30000", 10) || 30_000, 120_000));
const app = express();
app.disable("x-powered-by");
app.use(express.json({ limit: "24kb", strict: true }));
app.get("/health", (_req, res) => res.status(200).json({ status: "ok" }));
app.post("/api/chat", async (req, res) => {
  const authorization = req.header("authorization") ?? "";
  if (!authorization.startsWith("Bearer ") || !tokenMatches(authorization.slice(7), token)) {
    return res.status(401).json({ error: "Unauthorized" });
  }
  const payload = validateModelChatRequest(req.body, allowedModel);
  if (!payload) return res.status(400).json({ error: "Invalid model request" });

  try {
    const response = await fetch(upstream, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(payload),
      signal: AbortSignal.timeout(timeoutMs),
    });
    if (!response.body) return res.status(502).json({ error: "Model provider returned an empty response" });
    const reader = response.body.getReader();
    const chunks: Buffer[] = [];
    let totalBytes = 0;
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      totalBytes += value.byteLength;
      if (totalBytes > 128 * 1024) {
        await reader.cancel();
        return res.status(502).json({ error: "Model response exceeded limit" });
      }
      chunks.push(Buffer.from(value));
    }
    const text = Buffer.concat(chunks).toString("utf8");
    res.status(response.ok ? 200 : 502).type("application/json").send(text);
  } catch {
    res.status(502).json({ error: "Model provider unavailable" });
  }
});

const port = Number.parseInt(process.env.MODEL_PROXY_PORT ?? "3200", 10);
if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error("Invalid MODEL_PROXY_PORT");
app.listen(port, "0.0.0.0", () => console.log(`[model-proxy] listening on ${port}`));
