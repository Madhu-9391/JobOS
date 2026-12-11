package com.jobos.aiprovider.entity;

/**
 * The third-party providers a user can attach their own key to. Each has an adapter that
 * knows its endpoint and request shape (a later Phase 2b step) - deliberately a fixed
 * allowlist, never a user-supplied URL, so the server can't be pointed at internal hosts.
 * Must stay in sync with chk_user_ai_providers_type (V15).
 */
public enum ProviderType {
    OPENAI,
    ANTHROPIC,   // Claude
    GEMINI,      // Google Gemini
    GROQ,
    DEEPSEEK,
    TOGETHER,
    OPENROUTER
}
