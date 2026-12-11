package com.jobos.common.ai;

/**
 * One entry per distinct AI-dependent job across JobOS. AiHub resolves each to a provider via
 * jobos.ai.routing.tasks.<task> (lowercase name), except tasks pinned to the default provider.
 */
public enum AiTaskType {
    RESUME_TAILORING,
    RESUME_EXTRACTION,
    COVER_LETTER,
    INTERVIEW_PREP,
    CAREER_COACH,
    /** Route orchestration through the user's selected model or the lightweight automatic chain. */
    CAREER_ORCHESTRATION,
    ATS_KEYWORD_EXTRACTION,
    ATS_CONTEXTUAL_SCORING,
    FOLLOWUP_DRAFT,
    REFERRAL_DRAFT,
    APPLICATION_FORM_ANSWER,
    /**
     * Pinned: stored vectors live in a fixed-dimension pgvector column (vector(768), sized for
     * nomic-embed-text). A different embedding model has different dimensions and an
     * incompatible vector space, so routing or falling back elsewhere would silently corrupt
     * similarity scoring. Always uses the default provider until a re-embedding migration exists.
     */
    EMBEDDING(true);

    private final boolean pinnedToDefaultProvider;

    AiTaskType() {
        this(false);
    }

    AiTaskType(boolean pinnedToDefaultProvider) {
        this.pinnedToDefaultProvider = pinnedToDefaultProvider;
    }

    public boolean isPinnedToDefaultProvider() {
        return pinnedToDefaultProvider;
    }
}
