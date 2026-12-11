import { useEffect, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { enableBeastMode, disableBeastMode, triggerBeastModeRun, fetchBeastModeRuns, fetchBeastModeSettings, fetchWorkflowEvents } from "../api/beastmode";
import { apiErrorMessage } from "../api/errors";
import {connectCurrentBrowser,browserConnectError} from "../api/browserAgent";
import {fetchAutomationPreferences} from "../api/automationPreferences";

export default function BeastMode() {
  const queryClient = useQueryClient();
  const [atsThreshold, setAtsThreshold] = useState(75);
  const [maxApplicationsPerDay, setMaxApplicationsPerDay] = useState(5);
  const [actionMessage, setActionMessage] = useState<string | null>(null);

  const {
    data: settings,
    isLoading: settingsLoading,
    isError: settingsError,
    error: settingsErrorDetail,
    refetch: refetchSettings,
  } = useQuery({ queryKey: ["beast-mode-settings"], queryFn: fetchBeastModeSettings });

  useEffect(() => {
    if (settings) {
      setAtsThreshold(settings.atsThreshold);
      setMaxApplicationsPerDay(settings.maxApplicationsPerDay);
    }
  }, [settings]);

  const {
    data: runs,
    isLoading: runsLoading,
    isError: runsError,
    error: runsErrorDetail,
    refetch: refetchRuns,
  } = useQuery({
    queryKey: ["beast-mode-runs"],
    queryFn: fetchBeastModeRuns,
    refetchInterval: (query) => query.state.data?.some((run) => run.status === "RUNNING" || run.status === "DISCOVERING") ? 3000 : false,
  });

  const enableMutation = useMutation({
    mutationFn: () => enableBeastMode({ atsThreshold, maxApplicationsPerDay }),
    onSuccess: async () => {
      setActionMessage("Beast Mode settings saved and enabled.");
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["beast-mode-runs"] }),
        queryClient.invalidateQueries({ queryKey: ["beast-mode-settings"] }),
      ]);
    },
    onError: (error) => setActionMessage(apiErrorMessage(error, "Beast Mode could not be enabled.")),
  });

  const disableMutation = useMutation({
    mutationFn: disableBeastMode,
    onSuccess: async () => {
      setActionMessage("Beast Mode has been disabled.");
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["beast-mode-runs"] }),
        queryClient.invalidateQueries({ queryKey: ["beast-mode-settings"] }),
      ]);
    },
    onError: (error) => setActionMessage(apiErrorMessage(error, "Beast Mode could not be disabled.")),
  });

  const runMutation = useMutation({
    mutationFn: async () => {
      const preferences=await fetchAutomationPreferences();
      if(preferences.autoSubmitApplications) await connectCurrentBrowser();
      return triggerBeastModeRun({ atsThreshold, maxApplicationsPerDay });
    },
    onSuccess: async (run) => {
      setActionMessage(null);
      queryClient.setQueryData<Awaited<ReturnType<typeof fetchBeastModeRuns>>>(["beast-mode-runs"], previous =>
        [run, ...(previous ?? []).filter(item => item.id !== run.id)]);
      await queryClient.invalidateQueries({ queryKey: ["beast-mode-runs"] });
    },
    onError: (error) => setActionMessage(apiErrorMessage(error, browserConnectError(error))),
  });

  const invalidLimits = !Number.isInteger(atsThreshold) || atsThreshold < 50 || atsThreshold > 100 ||
    !Number.isInteger(maxApplicationsPerDay) || maxApplicationsPerDay < 1 || maxApplicationsPerDay > 100;
  const actionsPending = enableMutation.isPending || disableMutation.isPending || runMutation.isPending;

  return (
    <div className="min-h-screen bg-ink-950 text-mist-100">
      <main className="px-8 py-10 max-w-2xl mx-auto">
        <h1 className="font-display text-2xl font-semibold mb-2">🚀 Beast Mode</h1>
        <p className="text-mist-300 text-sm mb-8">
          Full automation pipeline: processes newly discovered and scored eligible jobs, tailors your resume, creates
          application packets, discovers verified contacts, sends opted-in referral/follow-up emails,
          and submits applications on supported employer portals when the matching automation permissions
          are enabled. Unsupported portals, CAPTCHA, MFA, legal declarations and unresolved required
          answers pause safely for your input.
        </p>

        <div className="rounded-lg border border-ink-700 bg-ink-900 p-5 mb-6 space-y-4">
          {settingsLoading && <p className="text-sm text-mist-300">Loading saved Beast Mode settings…</p>}
          {settingsError && <div className="rounded-lg border border-red-500/30 bg-red-500/5 p-3 text-sm" role="alert"><p>{apiErrorMessage(settingsErrorDetail, "Saved Beast Mode settings could not be loaded. Settings will not be overwritten until they are loaded.")}</p><button type="button" onClick={() => refetchSettings()} className="mt-2 text-signal-400 underline">Retry</button></div>}
          {settings && <p className="text-xs text-mist-300" role="status">Beast Mode is currently <strong className={settings.enabled ? "text-green-400" : "text-mist-100"}>{settings.enabled ? "enabled" : "disabled"}</strong>. Saved thresholds are loaded from your account.</p>}
          <div>
            <label className="block text-sm text-mist-300 mb-1.5">Minimum existing job-match ATS score to process</label>
            <input
              type="number" min={50} max={100} value={atsThreshold}
              onChange={(e) => setAtsThreshold(Number(e.target.value))}
              className="w-24 rounded border border-ink-700 bg-ink-800 px-3 py-1.5 text-sm"
            />
          </div>
          <div>
            <label className="block text-sm text-mist-300 mb-1.5">Maximum job packets processed per day</label>
            <input
              type="number" min={1} max={100} value={maxApplicationsPerDay}
              onChange={(e) => setMaxApplicationsPerDay(Number(e.target.value))}
              className="w-24 rounded border border-ink-700 bg-ink-800 px-3 py-1.5 text-sm"
            />
          </div>
          <p className="text-xs text-mist-300">A separate quality gate remains in place: the tailored resume must score 85+ to continue automatically; lower scores are sent to manual review.</p>
          <p className="text-xs text-mist-300 border-t border-ink-700 pt-4">
            Beast Mode performs the complete workflow automatically when each permission is enabled
            in Settings: contact discovery, verified referral sending, scheduled follow-ups and eligible
            employer-portal submissions. Auto-submit requires an explicit opt-in, an employer-domain
            allowlist and daily cap. CAPTCHA, MFA, consent/legal declarations and unknown required fields
            are never bypassed. <a href="/settings" className="text-signal-400 underline">Manage automation permissions</a>.
          </p>

          {actionMessage && <p className={`text-xs ${actionMessage.toLowerCase().includes("could not") ? "text-red-400" : "text-green-400"}`} role="status">{actionMessage}</p>}
          <div className="flex gap-2 pt-2">
            <button
              onClick={() => enableMutation.mutate()}
              disabled={invalidLimits || actionsPending || !settings || settingsError}
              className="rounded-lg bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950 hover:bg-signal-500 disabled:opacity-60"
            >
              {enableMutation.isPending ? "Saving…" : "Enable Beast Mode"}
            </button>
            <button
              onClick={() => disableMutation.mutate()}
              disabled={actionsPending || settingsLoading || settingsError || !settings}
              className="rounded-lg border border-ink-700 px-4 py-2 text-sm font-medium hover:bg-ink-800 disabled:opacity-60"
            >
              Disable
            </button>
            <button
              onClick={() => runMutation.mutate()}
              disabled={invalidLimits || actionsPending || !settings || settingsError}
              className="rounded-lg border border-signal-400/40 text-signal-400 px-4 py-2 text-sm font-medium hover:bg-signal-400/10 disabled:opacity-60"
            >
              {runMutation.isPending ? "Running…" : "Start Beast Mode"}
            </button>
          </div>
        </div>

        <h2 className="font-display text-lg font-semibold mb-3">Run history</h2>
        <div className="space-y-2">
          {runsLoading && <p className="text-sm text-mist-300">Loading run history…</p>}
          {runsError && <div className="rounded-lg border border-red-500/30 bg-red-500/5 p-3 text-sm" role="alert"><p>{apiErrorMessage(runsErrorDetail, "Beast Mode history could not be loaded.")}</p><button type="button" onClick={() => refetchRuns()} className="mt-2 text-signal-400 underline">Retry</button></div>}
          {runs?.map((run) => (
            <div key={run.id} className="rounded-lg border border-ink-700 bg-ink-900 p-4">
              <div className="flex justify-between items-center mb-2">
                <span className="text-xs font-mono uppercase text-signal-400">{run.status}</span>
                <span className="text-xs text-mist-300">{new Date(run.startedAt).toLocaleString()}</span>
              </div>
              {run.status === "DISCOVERING" && <p className="mb-2 text-sm text-mist-300" role="status">
                Waiting for discovery sources to finish importing and scoring jobs.
              </p>}
              <div className="grid grid-cols-2 sm:grid-cols-5 gap-2 text-xs text-mist-300">
                <div><span className="text-mist-100 font-semibold">{run.jobsScanned}</span> scanned</div>
                <div><span className="text-mist-100 font-semibold">{run.jobsQueuedForTailoring}</span> queued</div>
                <div><span className="text-mist-100 font-semibold">{run.applicationsCreated}</span> packets created</div>
                <div><span className="text-mist-100 font-semibold">{run.applicationsSubmitted}</span> confirmed submitted</div>
                <div><span className="text-mist-100 font-semibold">{run.referralsDrafted}</span> referral messages</div>
              </div>
              <WorkflowHistory runId={run.id} running={run.status === "RUNNING"} />
              {run.errors?.length > 0 && (
                <div className="mt-3 rounded border border-amber-500/30 bg-amber-500/5 p-3" role="status">
                  <p className="mb-1 text-xs font-semibold text-amber-300">{run.errors.length} issue(s) need attention</p>
                  <ul className="space-y-1 text-xs text-mist-300">
                    {run.errors.slice(0, 5).map((item, index) => (
                      <li key={`${item.jobId ?? "job"}-${index}`}>{item.error ?? "Job processing failed"}</li>
                    ))}
                    {run.errors.length > 5 && <li>And {run.errors.length - 5} more…</li>}
                  </ul>
                </div>
              )}
            </div>
          ))}
          {!runsLoading && !runsError && runs?.length === 0 && <p className="text-sm text-mist-300">No runs yet. Configure your thresholds and choose Start Beast Mode when ready.</p>}
        </div>
      </main>
    </div>
  );
}

function WorkflowHistory({ runId, running }: { runId: string; running: boolean }) {
  const [expanded, setExpanded] = useState(false);
  const events = useQuery({ queryKey: ["beast-workflow-events", runId], queryFn: () => fetchWorkflowEvents(runId), enabled: expanded, refetchInterval: running && expanded ? 3000 : false });
  return <div className="mt-3 text-xs">
    <button type="button" className="text-signal-400 underline" aria-expanded={expanded} onClick={() => setExpanded(!expanded)}>{expanded ? "Hide execution history" : "Show execution history"}</button>
    {expanded && <div className="mt-2 max-h-64 overflow-auto space-y-1">
      {events.isLoading && <p>Loading execution history…</p>}
      {events.isError && <button type="button" onClick={() => events.refetch()}>History unavailable. Retry</button>}
      {events.data?.length === 0 && <p>No recorded milestones for this run.</p>}
      {events.data?.map(event => <div key={event.id} className="border-b border-ink-700 py-1">{new Date(event.recordedAt).toLocaleString()} · Job {event.jobId.slice(0, 8)} · Attempt {event.attempt} · {event.stage.replace(/_/g, " ")}</div>)}
    </div>}
  </div>;
}
