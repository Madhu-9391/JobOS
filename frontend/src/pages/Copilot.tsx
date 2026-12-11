import { useNavigate, useParams, useSearchParams } from "react-router-dom";
import { useEffect, useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import {
  startCopilotSession, getCopilotSession, continueCopilotSession, refillField, interactWithCopilotSession, submitCopilotSession, discardCopilotSession, confirmCopilotSubmission, resolveCopilotNotSubmitted,
  type CopilotSession,
} from "../api/copilot";
import { apiErrorMessage } from "../api/errors";
import { connectCurrentBrowser, browserConnectError } from "../api/browserAgent";

const STATUS_LABELS: Record<string, { label: string; color: string }> = {
  AWAITING_REVIEW: { label: "Ready for your review", color: "text-signal-400" },
  BLOCKED_CAPTCHA: { label: "Blocked: CAPTCHA needs a human", color: "text-red-500" },
  BLOCKED_MFA: { label: "Blocked: verification code needed", color: "text-red-500" },
  BLOCKED_USER_INPUT: { label: "Your consent or declaration is required", color: "text-yellow-400" },
  BLOCKED_REQUIRED_FIELDS: { label: "Required form fields need attention", color: "text-yellow-400" },
  SUBMITTED: { label: "Submission confirmation detected", color: "text-green-500" },
  SUBMISSION_UNVERIFIED: { label: "Submission status unverified — check employer portal", color: "text-yellow-500" },
  FAILED: { label: "Application session failed", color: "text-red-500" },
  EXPIRED: { label: "Session expired — start a new session", color: "text-mist-300" },
  DISCARDED: { label: "Session discarded", color: "text-mist-300" },
};

export default function Copilot() {
  const { jobId } = useParams<{ jobId: string }>();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [searchParams] = useSearchParams();
  const requestedResumeId = searchParams.get("resumeId") ?? undefined;
  const existingSessionId = searchParams.get("sessionId") ?? undefined;
  const [session, setSession] = useState<CopilotSession | null>(null);
  const [editingSelector, setEditingSelector] = useState<string | null>(null);
  const [editValue, setEditValue] = useState("");
  const [browserInput, setBrowserInput] = useState("");

  const updateSession = (updated: CopilotSession) => {
    setSession(updated);
    if (updated.status === "SUBMITTED") {
      void Promise.all([
        queryClient.invalidateQueries({ queryKey: ["applications"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
        queryClient.invalidateQueries({ queryKey: ["job-catalog"] }),
        queryClient.invalidateQueries({ queryKey: ["career-os-overview"] }),
      ]);
    }
  };

  const startMutation = useMutation({
    mutationFn: async () => {
      if(existingSessionId) return getCopilotSession(existingSessionId);
      await connectCurrentBrowser();
      return startCopilotSession(jobId!, requestedResumeId);
    },
    onSuccess: (updated) => {
      updateSession(updated);
      if (!existingSessionId) {
        const next = new URLSearchParams(searchParams);
        next.set("sessionId", updated.id);
        navigate({search:next.toString()}, {replace:true});
      }
    },
  });

  const connectMutation = useMutation({
    mutationFn: connectCurrentBrowser,
    onSuccess: () => { if (!existingSessionId) startMutation.mutate(); },
  });

  const continueMutation = useMutation({
    mutationFn: () => continueCopilotSession(session!.id),
    onSuccess: updateSession,
  });

  const refillMutation = useMutation({
    mutationFn: ({ selector, value }: { selector: string; value: string }) =>
      refillField(session!.id, selector, value),
    onSuccess: (updated) => {
      updateSession(updated);
      setEditingSelector(null);
    },
  });

  const interactionMutation = useMutation({
    mutationFn: (action: Parameters<typeof interactWithCopilotSession>[1]) => interactWithCopilotSession(session!.id, action),
    onSuccess: (updated) => { updateSession(updated); setBrowserInput(""); },
  });

  const submitMutation = useMutation({
    mutationFn: () => submitCopilotSession(session!.id),
    onSuccess: updateSession,
  });

  const confirmMutation = useMutation({
    mutationFn: () => confirmCopilotSubmission(session!.id),
    onSuccess: () => {
      setSession((current) => current ? {
        ...current,
        status: "SUBMITTED",
        message: "You confirmed the employer portal showed a completed application. The tracker has been updated.",
      } : current);
      void Promise.all([
        queryClient.invalidateQueries({ queryKey: ["applications"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
        queryClient.invalidateQueries({ queryKey: ["job-catalog"] }),
        queryClient.invalidateQueries({ queryKey: ["career-os-overview"] }),
      ]);
    },
  });

  const resolveMutation = useMutation({
    mutationFn: () => resolveCopilotNotSubmitted(session!.id),
    onSuccess: () => navigate("/jobs"),
  });
  const discardMutation = useMutation({
    mutationFn: () => discardCopilotSession(session!.id),
    onSuccess: () => navigate("/jobs"),
  });

  useEffect(() => {
    if (jobId) startMutation.mutate();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [jobId, existingSessionId]);

  const status = session ? STATUS_LABELS[session.status] : null;
  const actionError = continueMutation.error ?? refillMutation.error ?? interactionMutation.error ?? submitMutation.error
    ?? confirmMutation.error ?? discardMutation.error ?? resolveMutation.error;
  const isBlocked = session?.status === "BLOCKED_CAPTCHA" || session?.status === "BLOCKED_MFA";
  const needsUserInput = session?.status === "BLOCKED_USER_INPUT" || session?.status === "BLOCKED_REQUIRED_FIELDS";

  return (
    <div className="min-h-screen bg-ink-950 text-mist-100">
      <main className="mx-auto max-w-5xl px-4 py-8 sm:px-6 lg:px-8">
        <h1 className="font-display text-2xl font-semibold mb-2">Application Copilot</h1>
        <p className="text-mist-300 text-sm mb-6">
          JobOS attaches the selected tailored PDF where a resume upload field is detected, fills supported fields and processes up to eight ordinary form steps. CAPTCHA, MFA, privacy declarations and required unknown answers remain manual checkpoints. Connect your browser once and approve Chrome's permission prompt. Complete login and checkpoints in the visible application tab, then select Continue here.
        </p>

        {startMutation.isPending && <p className="text-mist-300 text-sm">Opening the application form…</p>}
        {startMutation.isError && (
          <div className="mb-4 rounded-lg border border-red-500/30 bg-red-500/10 px-4 py-3 text-sm text-red-300" role="alert">
            <p>{apiErrorMessage(startMutation.error, browserConnectError(startMutation.error))}</p>
            {!existingSessionId && <button type="button" onClick={()=>connectMutation.mutate()} disabled={connectMutation.isPending||startMutation.isPending} className="mt-3 mr-3 rounded bg-signal-400 px-3 py-2 text-xs font-semibold text-ink-950 disabled:opacity-50">{connectMutation.isPending?"Connecting...":"Connect browser and retry"}</button>}
            {connectMutation.isError && <p className="mt-2 text-xs text-yellow-300">{apiErrorMessage(connectMutation.error,browserConnectError(connectMutation.error))}</p>}
            {existingSessionId && (
              <button type="button" onClick={() => navigate(`/copilot/${jobId}${requestedResumeId ? `?resumeId=${encodeURIComponent(requestedResumeId)}` : ""}`)}
                className="mt-3 rounded-md bg-signal-400 px-3 py-2 text-xs font-semibold text-ink-950">
                Start a new session
              </button>
            )}
            {!existingSessionId && (
              <button type="button" onClick={() => startMutation.mutate()} disabled={startMutation.isPending}
                className="mt-3 rounded-md border border-red-400/40 px-3 py-2 text-xs font-semibold disabled:opacity-50">
                Retry
              </button>
            )}
          </div>
        )}

        {actionError && (
          <div className="mb-4 rounded-lg border border-red-500/30 bg-red-500/10 px-4 py-3 text-sm text-red-300" role="alert">
            {apiErrorMessage(actionError, "That action could not be completed. Review the error and try again.")}
          </div>
        )}

        {session && (
          <>
            <div className="flex flex-wrap items-center gap-3 mb-4">
              <span className={`text-sm font-semibold ${status?.color}`}>{status?.label}</span>
              <span className="text-xs text-mist-300 font-mono">{session.platform}</span>
              <span className="text-xs text-mist-400">{session.pagesVisited ?? 1} page(s) inspected</span>
            </div>

            {session.message && (
              <div className="rounded-lg border border-ink-700 bg-ink-900 px-4 py-3 mb-4 text-sm text-mist-300">
                {session.message}
              </div>
            )}

            {["EXPIRED", "FAILED", "DISCARDED"].includes(session.status) && (
              <div className="mb-5 rounded-lg border border-ink-700 bg-ink-900 p-4 space-y-3">
                <p className="text-sm text-mist-300">This review session is no longer active. Its ownership and final status are retained, but the live browser page is not persisted. Start a new session to continue.</p>
                <div className="flex flex-wrap gap-2">
                  <button onClick={() => navigate(`/copilot/${jobId}${requestedResumeId ? `?resumeId=${encodeURIComponent(requestedResumeId)}` : ""}`)} className="rounded-lg bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950">
                    Start a new session
                  </button>
                  {session.applicationUrl && <a href={session.applicationUrl} target="_blank" rel="noreferrer" className="rounded-lg border border-ink-700 px-4 py-2 text-sm">Open employer application</a>}
                </div>
              </div>
            )}

            {!(["EXPIRED", "FAILED", "DISCARDED"].includes(session.status)) && <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
              <div className="min-w-0">
                <h2 className="text-sm font-semibold text-mist-300 mb-2">Live screenshot</h2>
                {session.screenshotBase64 ? (
                  <img src={`data:image/png;base64,${session.screenshotBase64}`} alt="Application form screenshot"
                    onClick={(event) => {
                      const image = event.currentTarget;
                      const rect = image.getBoundingClientRect();
                      interactionMutation.mutate({ action: "click", x: (event.clientX - rect.left) * (image.naturalWidth / rect.width), y: (event.clientY - rect.top) * (image.naturalHeight / rect.height) });
                    }}
                    className="w-full cursor-crosshair rounded-lg border border-ink-700" />
                ) : (
                  <div className="rounded-lg border border-ink-700 bg-ink-900 p-6 text-sm text-mist-300">Screenshot unavailable. You can still review the detected form fields.</div>
                )}
              </div>

              <div className="lg:col-span-2 rounded-lg border border-ink-700 bg-ink-900 p-3">
                <p className="mb-2 text-xs text-mist-300">Interactive browser handoff: click the screenshot to focus a field, then type. Passwords and MFA codes are forwarded only to this short-lived browser session and are never saved.</p>
                <div className="flex flex-wrap gap-2">
                  <input type="password" value={browserInput} onChange={(event) => setBrowserInput(event.target.value)} placeholder="Type into focused browser field"
                    className="min-w-56 flex-1 rounded border border-ink-700 bg-ink-800 px-3 py-2 text-sm" />
                  <button type="button" onClick={() => browserInput && interactionMutation.mutate({ action: "type", text: browserInput })} disabled={!browserInput || interactionMutation.isPending}
                    className="rounded bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950 disabled:opacity-50">Send securely</button>
                  {(["Tab", "Enter", "Escape"] as const).map((key) => <button key={key} type="button" onClick={() => interactionMutation.mutate({ action: "key", key })} disabled={interactionMutation.isPending} className="rounded border border-ink-700 px-3 py-2 text-xs disabled:opacity-50">{key}</button>)}
                </div>
              </div>

              <div>
                <h2 className="text-sm font-semibold text-mist-300 mb-2">Detected fields</h2>
                <div className="space-y-2 max-h-[500px] overflow-y-auto">
                  {session.detectedFields.map((field) => (
                    <div key={field.selector} className="rounded-lg border border-ink-700 bg-ink-900 p-3">
                      <p className="text-xs text-mist-300 mb-1">
                        {field.label} {field.required && <span className="text-signal-400">*</span>}
                      </p>
                      {field.fieldType === "file" ? (
                        <p className="text-xs text-mist-300 italic">{field.filledValue ? `Attached: ${field.filledValue}` : "Resume attachment not found — attach manually"}</p>
                      ) : field.fieldType === "checkbox" ? (
                        <div className="flex items-center gap-2">
                          <span className="text-xs text-mist-300 italic">{field.filledValue ? "Checked" : "Requires your review"}</span>
                          <button onClick={() => refillMutation.mutate({ selector: field.selector, value: field.filledValue ? "false" : "true" })} disabled={refillMutation.isPending} className="text-xs text-signal-400 underline disabled:opacity-50">{field.filledValue ? "Uncheck" : "Check after review"}</button>
                        </div>
                      ) : editingSelector === field.selector ? (
                        <div className="flex gap-1">
                          <input
                            value={editValue}
                            onChange={(e) => setEditValue(e.target.value)}
                            disabled={refillMutation.isPending}
                            className="flex-1 rounded border border-ink-700 bg-ink-800 px-2 py-1 text-xs disabled:opacity-50"
                          />
                          <button
                            onClick={() => refillMutation.mutate({ selector: field.selector, value: editValue })}
                            disabled={refillMutation.isPending}
                            className="rounded bg-signal-400 px-2 py-1 text-xs font-semibold text-ink-950 disabled:opacity-50"
                          >
                            Save
                          </button>
                        </div>
                      ) : (
                        <button
                          onClick={() => {
                            setEditingSelector(field.selector);
                            setEditValue(field.filledValue ?? "");
                          }}
                          disabled={refillMutation.isPending}
                          className="text-sm text-left w-full hover:text-signal-400 disabled:opacity-50"
                        >
                          {field.filledValue || <span className="italic text-mist-300">empty — click to fill</span>}
                        </button>
                      )}
                    </div>
                  ))}
                </div>
              </div>
            </div>}

            {session.unresolvedRequiredFields && session.unresolvedRequiredFields.length > 0 && (
              <div className="mt-4 rounded-lg border border-yellow-500/30 bg-yellow-500/10 p-3">
                <p className="text-xs font-semibold text-yellow-400 mb-2">Needs your attention</p>
                <ul className="list-disc pl-5 text-xs text-mist-300">{session.unresolvedRequiredFields.map((field) => <li key={field}>{field}</li>)}</ul>
              </div>
            )}

            {session.status !== "SUBMITTED" && session.status !== "SUBMISSION_UNVERIFIED" && session.status !== "EXPIRED" && session.status !== "DISCARDED" && session.status !== "FAILED" && (
              <div className="flex flex-wrap gap-3 mt-6">
                {!isBlocked && <button onClick={() => continueMutation.mutate()} disabled={continueMutation.isPending || refillMutation.isPending} className="rounded-lg border border-ink-700 px-4 py-2.5 text-sm hover:bg-ink-800 disabled:opacity-60">{continueMutation.isPending ? "Continuing…" : "Continue to next step"}</button>}
                {!isBlocked && <button onClick={() => submitMutation.mutate()} disabled={submitMutation.isPending || session.status !== "AWAITING_REVIEW"} className="rounded-lg bg-signal-400 px-5 py-2.5 text-sm font-semibold text-ink-950 hover:bg-signal-500 disabled:opacity-60">{submitMutation.isPending ? "Submitting…" : "Looks good — submit"}</button>}
                <button onClick={() => discardMutation.mutate()} disabled={discardMutation.isPending} className="rounded-lg border border-ink-700 px-5 py-2.5 text-sm font-medium hover:bg-ink-800 disabled:opacity-60">{discardMutation.isPending ? "Discarding…" : "Discard session"}</button>
              </div>
            )}

            {needsUserInput && (
              <p className="mt-3 text-xs text-yellow-400">Fill or check the highlighted required fields, then use Continue. Do not check legal or consent declarations unless you have read and personally agree to them.</p>
            )}

            {isBlocked && (
              <div className="mt-6">
                <a
                  href={session.applicationUrl}
                  target="_blank"
                  rel="noreferrer"
                  className="rounded-lg bg-signal-400 px-5 py-2.5 text-sm font-semibold text-ink-950 hover:bg-signal-500 inline-block"
                >
                  Open application in a new tab to finish manually →
                </a>
              </div>
            )}

            {session.status === "SUBMITTED" && (
              <div className="mt-6 space-y-3 rounded border border-green-500/30 p-4">
                <p className="text-sm text-green-400">Application confirmed and saved. Contact outreach and follow-ups follow your saved permissions.</p>
                <div className="flex gap-3">
                  <button type="button" onClick={()=>navigate("/applications")} className="rounded bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950">View application tracker</button>
                  <button type="button" onClick={()=>navigate("/jobs")} className="rounded border border-ink-700 px-4 py-2 text-sm">Find next job</button>
                </div>
              </div>
            )}
            {["SUBMISSION_UNVERIFIED","AWAITING_REVIEW","EXPIRED"].includes(session.status) && (
              <div className="mt-6 rounded-lg border border-yellow-500/30 bg-yellow-500/10 p-4 text-sm text-yellow-400 space-y-3">
                <p>If you submitted directly in Chrome, or JobOS could not verify the result, check the employer portal or confirmation email before marking it Applied.</p>
                <button type="button" onClick={()=>{if(window.confirm("Have you verified that the employer received this application?"))confirmMutation.mutate();}} disabled={confirmMutation.isPending||submitMutation.isPending} className="rounded bg-yellow-400 px-3 py-2 text-xs font-semibold text-ink-950 disabled:opacity-60">
                  {confirmMutation.isPending?"Updating tracker...":"I verified it - mark as Applied"}
                </button>
                {session.status==="SUBMISSION_UNVERIFIED" && <button type="button" disabled={resolveMutation.isPending||confirmMutation.isPending||submitMutation.isPending} onClick={()=>{if(window.confirm("Have you verified that the employer did NOT receive this application?"))resolveMutation.mutate();}} className="ml-3 text-xs underline">I verified no submission</button>}
              </div>
            )}
          </>
        )}
      </main>
    </div>
  );
}
