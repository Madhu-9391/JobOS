import { Link, useParams } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { createApplication } from "../api/applications";
import { fetchJobDetails } from "../api/jobs";
import { isLinkedInApplication } from "../api/linkedinJobs";
import { apiErrorMessage } from "../api/errors";
import { fetchAiExecutionStatus,fetchRouting,fetchCloudSettings,providerLabel } from "../api/aiProviders";
import {
  fetchResumeDiff,
  fetchResumeDownloadLink,
  fetchVersionHistory,
  rollbackToVersion,
  tailorResume,
  type ResumeDownloadLink,
} from "../api/tailoring";

export default function TailoredResume() {
  const { jobId } = useParams<{ jobId: string }>();
  const queryClient = useQueryClient();
  const job = useQuery({
    queryKey: ["job-detail", jobId],
    queryFn: () => fetchJobDetails(jobId!),
    enabled: !!jobId,
  });
  const linkedinUrl = job.data && isLinkedInApplication(job.data.applyUrl) ? job.data.applyUrl : null;
  const [downloadLink, setDownloadLink] = useState<ResumeDownloadLink | null>(null);

  const aiRouting=useQuery({queryKey:["ai-routing"],queryFn:fetchRouting});
  const aiSettings=useQuery({queryKey:["ai-settings"],queryFn:fetchCloudSettings});
  const aiActivity=useQuery({queryKey:["ai-execution-status"],queryFn:fetchAiExecutionStatus,refetchInterval:2500,retry:false});
  const versionsQuery = useQuery({
    queryKey: ["version-history", jobId],
    queryFn: () => fetchVersionHistory(jobId!),
    enabled: !!jobId,
  });

  const tailorMutation = useMutation({
    mutationFn: () => tailorResume(jobId!),
    onSuccess: async () => {
      setDownloadLink(null);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["version-history", jobId] }),
        queryClient.invalidateQueries({ queryKey: ["master-resume"] }),
        queryClient.invalidateQueries({ queryKey: ["job-catalog"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
        queryClient.invalidateQueries({ queryKey: ["career-os-overview"] }),
      ]);
    },
  });

  // A page refresh must display the existing version, not start another expensive AI run.
  const activeVersion = versionsQuery.data?.find((version) => version.isActive) ?? null;
  const selectedResumeId = tailorMutation.data?.id ?? activeVersion?.id ?? null;

  const diffQuery = useQuery({
    queryKey: ["resume-diff", selectedResumeId],
    queryFn: () => fetchResumeDiff(selectedResumeId!),
    enabled: !!selectedResumeId,
  });

  const downloadMutation = useMutation({
    mutationFn: ({ resumeId, format }: { resumeId: string; format: "pdf" | "docx" }) =>
      fetchResumeDownloadLink(resumeId, format),
    onSuccess: (data) => setDownloadLink(data),
  });

  const trackMutation = useMutation({
    mutationFn: () => createApplication(jobId!, selectedResumeId ?? undefined),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["applications"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
        queryClient.invalidateQueries({ queryKey: ["job-catalog"] }),
        queryClient.invalidateQueries({ queryKey: ["career-os-overview"] }),
      ]);
    },
  });

  const rollbackMutation = useMutation({
    mutationFn: (resumeId: string) => rollbackToVersion(resumeId),
    onSuccess: async () => {
      tailorMutation.reset();
      setDownloadLink(null);
      await queryClient.invalidateQueries({ queryKey: ["version-history", jobId] });
    },
  });

  const selectedVersion = versionsQuery.data?.find((version) => version.id === selectedResumeId) ?? null;
  const atsAfter = diffQuery.data?.atsAfter ?? selectedVersion?.atsScore ?? null;
  const atsBefore = diffQuery.data?.atsBefore ?? null;
  const addedKeywords = diffQuery.data?.addedKeywords ?? tailorMutation.data?.addedKeywords ?? [];
  const removedKeywords = diffQuery.data?.removedKeywords ?? tailorMutation.data?.removedKeywords ?? [];

  if (!jobId) {
    return <main className="mx-auto max-w-3xl px-6 py-10 text-mist-100"><h1 className="text-2xl font-semibold">Missing job</h1><p className="mt-2 text-sm text-mist-300">Choose a job before tailoring a resume.</p><Link to="/jobs" className="mt-4 inline-block text-signal-400 hover:underline">Back to Jobs</Link></main>;
  }

  return (
    <div className="min-h-screen bg-ink-950 text-mist-100">
      <main className="mx-auto max-w-3xl px-6 py-10">
        <div className="mb-6 flex flex-wrap items-start justify-between gap-3">
          <div>
            <h1 className="font-display text-2xl font-semibold">Tailored resume</h1>
            <p className="mt-1 text-sm text-mist-300">Generate a job-specific version, review the changes, and keep previous versions.</p>
          </div>
          <Link to="/jobs" className="text-sm text-signal-400 hover:underline">Back to Jobs</Link>
        </div>

        <section className="mb-6 rounded-lg border border-ink-700 bg-ink-900 p-4">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <p className="text-sm font-medium">{activeVersion ? `Active tailored version v${activeVersion.version}` : "No tailored version yet"}</p>
              <p className="mt-1 text-xs text-mist-300">Generating a new version is an explicit action. Refreshing this page will not run tailoring again.</p>
            </div>
            <button
              type="button"
              onClick={() => { setDownloadLink(null); tailorMutation.mutate(); }}
              disabled={tailorMutation.isPending}
              className="rounded-lg bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950 disabled:opacity-60"
            >
              {tailorMutation.isPending ? "Tailoring…" : activeVersion ? "Generate new version" : "Generate tailored resume"}
            </button>
          </div>
          {tailorMutation.isPending && <p className="mt-3 text-sm text-mist-300" role="status">Working on your resume. This includes baseline ATS assessment, rewriting, validation and document compilation. The previous version stays available until the new version is saved.</p>}
          <div className="mt-4 grid gap-2 sm:grid-cols-2">
            {(["ATS_KEYWORD_EXTRACTION","ATS_CONTEXTUAL_SCORING","RESUME_TAILORING","EMBEDDING"] as const).map(task=>{
              const label={ATS_KEYWORD_EXTRACTION:"Job requirements",ATS_CONTEXTUAL_SCORING:"ATS assessment",RESUME_TAILORING:"Resume rewrite",EMBEDDING:"Semantic comparison"}[task];
              const route=aiRouting.data?.find(r=>r.task===task);
              const actual=aiActivity.data?.find(r=>r.task===task);
              const selected=task==="EMBEDDING"?"Fixed local embedding model":route?.localOnly?"Local Ollama"+(route.modelId?" / "+route.modelId:""):aiSettings.data?.cloudEnabled===false?"Local (cloud disabled)":route?.providerType?providerLabel(route.providerType)+" / "+(route.modelId??"Automatic within provider"):"Automatic";
              return <div key={task} className="rounded border border-ink-700 bg-ink-950 p-3 text-xs space-y-1"><p className="font-semibold">{label}</p><p className="text-mist-300">Selected: {selected}</p>{actual&&<><p className={actual.state==="FAILED"?"text-red-400":actual.state==="SUCCEEDED"?"text-green-400":"text-mist-200"}>{actual.state}: {actual.provider??""} {actual.model??""}</p>{actual.reason&&<p className="text-amber-300">{actual.reason.replace(/_/g," ")}</p>}<p className="text-mist-400">Latest account call: {new Date(actual.updatedAt).toLocaleTimeString()}</p></>}</div>;
            })}
          </div>
          <p className="mt-2 text-xs text-mist-300">These are actual latest account-level inference calls; background jobs may also update them. <Link to="/settings" className="text-signal-400 underline">Change task models</Link></p>
          {tailorMutation.isError && <p className="mt-3 text-sm text-red-400" role="alert">{apiErrorMessage(tailorMutation.error, "Resume tailoring failed. Check your master resume and AI provider connection.")}</p>}
          {versionsQuery.isError && <div className="mt-3 text-xs text-red-400" role="alert"><p>{apiErrorMessage(versionsQuery.error, "Resume version history could not be loaded.")}</p><button type="button" onClick={() => versionsQuery.refetch()} className="mt-1 underline">Retry</button></div>}
          {versionsQuery.isLoading && <p className="mt-3 text-xs text-mist-300">Loading existing resume versions…</p>}
        </section>

        {linkedinUrl && (
          <section className="mb-6 rounded-lg border border-ink-700 bg-ink-900 p-4">
            <h2 className="mb-3 text-sm font-semibold">LinkedIn application</h2>
            <div className="flex flex-wrap gap-3">
              <a href={linkedinUrl} target="_blank" rel="noreferrer" className="rounded-lg border border-signal-400/50 px-4 py-2 text-sm font-semibold text-signal-400">Open LinkedIn to apply</a>
              {trackMutation.isSuccess ? (
                <Link to="/applications" className="rounded-lg border border-ink-700 px-4 py-2 text-sm text-signal-400">Open application tracker</Link>
              ) : (
                <button type="button" onClick={() => trackMutation.mutate()} disabled={trackMutation.isPending} className="rounded-lg border border-ink-700 px-4 py-2 text-sm font-medium disabled:opacity-60">
                  {trackMutation.isPending ? "Saving..." : "Save to application tracker"}
                </button>
              )}
            </div>
            {trackMutation.isError && <p className="mt-3 text-xs text-red-400" role="alert">{apiErrorMessage(trackMutation.error, "The application could not be saved.")}</p>}
          </section>
        )}

        {selectedResumeId && (
          <>
            <div className="mb-6 grid grid-cols-2 gap-3">
              <div className="rounded-lg border border-ink-700 bg-ink-900 px-4 py-3">
                <p className="mb-1 text-xs uppercase tracking-wide text-mist-300">ATS before</p>
                <p className="font-display text-xl font-semibold">{atsBefore ?? "—"}</p>
              </div>
              <div className="rounded-lg border border-signal-400/40 bg-signal-400/10 px-4 py-3">
                <p className="mb-1 text-xs uppercase tracking-wide text-signal-400">ATS after</p>
                <p className="font-display text-xl font-semibold text-signal-400">{atsAfter ?? "Pending"}</p>
              </div>
            </div>

            <section className="mb-6 rounded-lg border border-ink-700 bg-ink-900 p-4">
              <h2 className="mb-3 text-sm font-semibold">JobOS match assessment</h2>
              {atsBefore !== null && atsAfter !== null && <p>Score change: {atsAfter - atsBefore} points{atsBefore > 0 && ` (${((atsAfter - atsBefore) * 100 / atsBefore).toFixed(1)}%)`}</p>}
              {diffQuery.data && (diffQuery.data.matchedSkills && diffQuery.data.missingSkills ? <>
                <p>Matched skills: {diffQuery.data.matchedSkills.join(", ") || "None"}</p>
                <p>Missing required skills: {diffQuery.data.missingSkills.join(", ") || "None"}</p>
              </> : <p>Keyword results were not recorded for this version.</p>)}
            </section>
            <section className="mb-6 rounded-lg border border-ink-700 bg-ink-900 p-4">
              <h2 className="mb-3 text-sm font-semibold">Resume files</h2>
              <div className="flex flex-wrap gap-3">
                {(["pdf", "docx"] as const).map((format) => (
                  <button
                    key={format}
                    type="button"
                    onClick={() => downloadMutation.mutate({ resumeId: selectedResumeId, format })}
                    disabled={downloadMutation.isPending}
                    className="rounded-lg border border-ink-700 px-4 py-2 text-sm hover:border-signal-400 disabled:opacity-50"
                  >
                    {downloadMutation.isPending && downloadMutation.variables?.format === format
                      ? `Preparing ${format.toUpperCase()}…` : `Get ${format.toUpperCase()} download`}
                  </button>
                ))}
                {downloadLink?.downloadUrl && <a href={downloadLink.downloadUrl} target="_blank" rel="noreferrer" className="rounded-lg bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950">Download {downloadLink.format.toUpperCase()}</a>}
              </div>
              {downloadMutation.isError && <p className="mt-3 text-xs text-red-400" role="alert">{apiErrorMessage(downloadMutation.error, "This file is not available for this version yet.")}</p>}
              <p className="mt-3 text-xs text-mist-300">Download links are generated on demand and expire after one hour.</p>
            </section>

            <div className="mb-6 flex flex-wrap gap-3">
              {!linkedinUrl && job.isSuccess && (
                <Link to={`/copilot/${jobId}?resumeId=${selectedResumeId}`} className="rounded-lg border border-signal-400/50 px-4 py-2 text-sm font-semibold text-signal-400 hover:bg-signal-400/10">Open Application Copilot</Link>
              )}
              <Link to={`/profile-sync?resumeId=${selectedResumeId}`} className="rounded-lg border border-ink-700 bg-ink-900 px-4 py-2 text-sm font-semibold hover:border-signal-400">Sync to Naukri or Wellfound</Link>
              {!linkedinUrl && (
                <button type="button" onClick={() => trackMutation.mutate()} disabled={trackMutation.isPending || trackMutation.isSuccess} className="rounded-lg border border-ink-700 bg-ink-900 px-4 py-2 text-sm font-medium disabled:opacity-60">
                  {trackMutation.isSuccess ? "Tracked ✓" : trackMutation.isPending ? "Tracking…" : "Track this application"}
                </button>
              )}
            </div>
            {!linkedinUrl && trackMutation.isSuccess && <p className="mb-4 text-xs text-green-400" role="status">Application added to your tracker.</p>}
            {!linkedinUrl && trackMutation.isError && <p className="mb-4 text-xs text-red-400" role="alert">{apiErrorMessage(trackMutation.error, "The application could not be created.")}</p>}

            {(addedKeywords.length > 0 || removedKeywords.length > 0) && <div className="mb-8 flex flex-wrap gap-1.5">
              {addedKeywords.map((keyword) => <span key={`add-${keyword}`} className="rounded-full border border-green-500/20 bg-green-500/10 px-2 py-0.5 text-xs text-green-400">+ {keyword}</span>)}
              {removedKeywords.map((keyword) => <span key={`remove-${keyword}`} className="rounded-full border border-red-500/20 bg-red-500/10 px-2 py-0.5 text-xs text-red-400">− {keyword}</span>)}
            </div>}

            {diffQuery.isError && <p className="mb-3 text-xs text-red-400" role="alert">{apiErrorMessage(diffQuery.error, "The resume comparison could not be loaded.")}</p>}
            {diffQuery.data && <div>
              <h2 className="mb-3 font-display text-lg font-semibold">Diff view</h2>
              <pre className="overflow-x-auto rounded-lg border border-ink-700 bg-ink-900 p-4 font-mono text-xs leading-relaxed">
                {diffQuery.data.lines.map((line, index) => <div key={index} className={line.type === "INSERT" ? "bg-green-500/10 text-green-400" : line.type === "DELETE" ? "bg-red-500/10 text-red-400 line-through" : "text-mist-300"}>{line.type === "INSERT" ? "+ " : line.type === "DELETE" ? "- " : "  "}{line.text}</div>)}
              </pre>
            </div>}
          </>
        )}

        {versionsQuery.data && versionsQuery.data.length > 0 && (
          <section className="mt-8">
            <h2 className="mb-3 font-display text-lg font-semibold">Version history</h2>
            <div className="space-y-2">
              {versionsQuery.data.map((version) => (
                <div key={version.id} className={`flex flex-wrap items-center justify-between gap-3 rounded-lg border px-4 py-3 ${version.isActive ? "border-signal-400/40 bg-signal-400/5" : "border-ink-700 bg-ink-900"}`}>
                  <div className="flex flex-wrap items-center gap-3">
                    <span className="text-sm font-medium">v{version.version}</span>
                    {version.atsScore != null && <span className="text-xs text-mist-300">ATS {version.atsScore}</span>}
                    <span className="text-xs text-mist-300">{new Date(version.createdAt).toLocaleDateString()}</span>
                    {version.isActive && <span className="text-xs font-semibold text-signal-400">Active</span>}
                  </div>
                  {!version.isActive && <button type="button" onClick={() => rollbackMutation.mutate(version.id)} disabled={rollbackMutation.isPending} className="text-xs text-signal-400 hover:underline disabled:opacity-60">{rollbackMutation.isPending ? "Restoring…" : "Restore this version"}</button>}
                </div>
              ))}
            </div>
            {rollbackMutation.isError && <p className="mt-3 text-xs text-red-400" role="alert">{apiErrorMessage(rollbackMutation.error, "The previous version could not be restored.")}</p>}
          </section>
        )}
      </main>
    </div>
  );
}
