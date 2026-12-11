import { useState } from "react";
import LinkedInJobImport from "./LinkedInJobImport";
import { isLinkedInApplication } from "../api/linkedinJobs";
import { Link } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { fetchJobCatalog, fetchJobDetails, rescoreJobs, setJobSaved, updateMatchStatus, type JobCatalogItem } from "../api/jobs";
import { apiErrorMessage } from "../api/errors";
import { fetchPrediction } from "../api/predictions";
import { generateCoverLetter, fetchCoverLetter } from "../api/coverLetters";
import { generateInterviewPrep, fetchInterviewPrep } from "../api/interviewPrep";
import { createApplication, fetchApplications } from "../api/applications";

const PRIORITY_STYLES: Record<NonNullable<JobCatalogItem["priority"]>, string> = {
  GREEN: "bg-green-500/15 text-green-500 border-green-500/30",
  YELLOW: "bg-yellow-500/15 text-yellow-500 border-yellow-500/30",
  RED: "bg-red-500/15 text-red-500 border-red-500/30",
};

function JobCard({ job, tracked, trackingDataAvailable }: { job: JobCatalogItem; tracked: boolean; trackingDataAvailable: boolean }) {
  const queryClient = useQueryClient();
  const [showPrediction, setShowPrediction] = useState(false);
  const [showDetails, setShowDetails] = useState(false);
  const statusMutation = useMutation({
    mutationFn: (status: string) => updateMatchStatus(job.matchId!, status),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["job-catalog"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
      ]);
    },
  });
  const savedMutation = useMutation({
    mutationFn: () => setJobSaved(job.jobId, !job.saved),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["job-catalog"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
      ]);
    },
  });
  const applicationMutation = useMutation({
    mutationFn: () => createApplication(job.jobId),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["applications"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
        queryClient.invalidateQueries({ queryKey: ["job-catalog"] }),
        queryClient.invalidateQueries({ queryKey: ["career-os-overview"] }),
      ]);
    },
  });

  const { data: prediction, isLoading: predictionLoading, isError: predictionError } = useQuery({
    queryKey: ["prediction", job.jobId],
    queryFn: () => fetchPrediction(job.jobId),
    enabled: showPrediction && job.scored,
  });
  const { data: details, isLoading: detailsLoading, isError: detailsError, error: detailsErrorDetail } = useQuery({
    queryKey: ["job-details", job.jobId],
    queryFn: () => fetchJobDetails(job.jobId),
    enabled: showDetails,
  });

  const [coverLetterId, setCoverLetterId] = useState<string | null>(null);
  const generateCoverLetterMutation = useMutation({
    mutationFn: () => generateCoverLetter(job.jobId),
    onSuccess: (cl) => setCoverLetterId(cl.id),
  });
  const { data: coverLetter, isError: coverLetterError, error: coverLetterErrorDetail } = useQuery({
    queryKey: ["cover-letter", coverLetterId],
    queryFn: () => fetchCoverLetter(coverLetterId!),
    enabled: !!coverLetterId,
    refetchInterval: (query) => (query.state.data?.status === "PENDING" ? 2000 : false),
  });

  const [interviewPrepId, setInterviewPrepId] = useState<string | null>(null);
  const generateInterviewPrepMutation = useMutation({
    mutationFn: () => generateInterviewPrep(job.jobId),
    onSuccess: (prep) => setInterviewPrepId(prep.id),
  });
  const { data: interviewPrep, isError: interviewPrepError, error: interviewPrepErrorDetail } = useQuery({
    queryKey: ["interview-prep", interviewPrepId],
    queryFn: () => fetchInterviewPrep(interviewPrepId!),
    enabled: !!interviewPrepId,
    refetchInterval: (query) => (query.state.data?.status === "PENDING" ? 2000 : false),
  });

  return (
    <div className="rounded-xl border border-ink-700 bg-ink-900 p-5">
      <div className="flex items-start justify-between gap-4">
        <div>
          <h3 className="font-display text-base font-semibold text-mist-100">{job.title}</h3>
          <p className="text-sm text-mist-300">
            {job.company}
            {job.location ? ` · ${job.location}` : ""}
            {job.remoteType ? ` · ${job.remoteType}` : ""}
          </p>
        </div>
        <div className={`shrink-0 rounded-full border px-3 py-1 text-xs font-mono font-semibold ${
          job.priority ? PRIORITY_STYLES[job.priority] : "border-ink-700 text-mist-300"
        }`}>
          {job.scored ? `${job.contextualRationale?.startsWith("PRELIMINARY:") ? "Preliminary" : "ATS"} ${job.atsScore}` : "Awaiting scoring"}
        </div>
      </div>

      {job.contextualRationale && <p className="mt-2 text-xs text-mist-300">{job.contextualRationale}</p>}

      <div className="mt-3 flex flex-wrap gap-1.5">
        {job.contextualScore != null && <span className="rounded-full bg-signal-400/10 text-signal-300 border border-signal-400/20 px-2 py-0.5 text-xs">
          Contextual fit {job.contextualScore}/60
        </span>}
        {job.matchedSkills.slice(0, 6).map((skill) => (
          <span key={skill} className="rounded-full bg-green-500/10 text-green-500 border border-green-500/20 px-2 py-0.5 text-xs">
            {skill}
          </span>
        ))}
        {job.missingSkills.slice(0, 4).map((skill) => (
          <span key={skill} className="rounded-full bg-ink-800 text-mist-300 border border-ink-700 px-2 py-0.5 text-xs">
            missing: {skill}
          </span>
        ))}
      </div>

      <div className="mt-4 flex items-center gap-3 text-sm">
        <a
          href={job.applyUrl}
          target="_blank"
          rel="noreferrer"
          className="text-signal-400 hover:text-signal-500 font-medium"
        >
          {isLinkedInApplication(job.applyUrl) ? "Open LinkedIn posting" : "View posting"} →
        </a>
        <Link
          to={`/tailor/${job.jobId}`}
          className="text-signal-400 hover:text-signal-500 font-medium"
        >
          Tailor resume
        </Link>
        {!isLinkedInApplication(job.applyUrl) && (<Link
          to={`/copilot/${job.jobId}`}
          className="text-signal-400 hover:text-signal-500 font-medium"
        >
          Auto-fill application
        </Link>)}
        <button
          onClick={() => setShowPrediction(!showPrediction)}
          disabled={!job.scored}
          className="text-mist-300 hover:text-mist-100"
        >
          {!job.scored ? "Score to predict" : showPrediction ? "Hide prediction" : "Predict"}
        </button>
        <button
          onClick={() => generateCoverLetterMutation.mutate()}
          disabled={generateCoverLetterMutation.isPending || coverLetter?.status === "PENDING"}
          className="text-mist-300 hover:text-mist-100"
        >
          {coverLetter?.status === "PENDING" ? "Generating…" : "Cover letter"}
        </button>
        <button
          onClick={() => generateInterviewPrepMutation.mutate()}
          disabled={generateInterviewPrepMutation.isPending || interviewPrep?.status === "PENDING"}
          className="text-mist-300 hover:text-mist-100"
        >
          {interviewPrep?.status === "PENDING" ? "Generating…" : "Interview prep"}
        </button>
        <button
          onClick={() => savedMutation.mutate()}
          disabled={savedMutation.isPending}
          className="text-mist-300 hover:text-mist-100 disabled:opacity-50"
        >
          {job.saved ? "Unsave" : "Save job"}
        </button>
        <button
          onClick={() => statusMutation.mutate("HIDDEN")}
          disabled={!job.matchId || statusMutation.isPending}
          className="text-mist-300 hover:text-mist-100 disabled:opacity-40"
        >
          Hide
        </button>
        <button onClick={() => setShowDetails((value) => !value)} className="text-mist-300 hover:text-mist-100">
          {showDetails ? "Hide details" : "Job details"}
        </button>
        {!trackingDataAvailable ? (
          <span className="text-xs text-amber-300" title="Application status could not be verified">Application status unavailable</span>
        ) : tracked ? (
          <Link to="/applications" className="text-green-400 hover:text-green-300">Tracked in Applications</Link>
        ) : (
          <button
            onClick={() => applicationMutation.mutate()}
            disabled={applicationMutation.isPending}
            className="text-signal-400 hover:text-signal-300 disabled:opacity-50"
          >
            {applicationMutation.isPending ? "Tracking…" : "Track application"}
          </button>
        )}
      </div>

      {statusMutation.isError && <p role="alert" className="mt-3 text-xs text-red-400">{apiErrorMessage(statusMutation.error, "Could not update this job's status.")}</p>}
      {generateCoverLetterMutation.isError && <p role="alert" className="mt-3 text-xs text-red-400">{apiErrorMessage(generateCoverLetterMutation.error, "Cover letter generation could not be started.")}</p>}
      {coverLetterError && <p role="alert" className="mt-3 text-xs text-red-400">{apiErrorMessage(coverLetterErrorDetail, "Cover letter status could not be loaded.")}</p>}
      {generateInterviewPrepMutation.isError && <p role="alert" className="mt-3 text-xs text-red-400">{apiErrorMessage(generateInterviewPrepMutation.error, "Interview preparation could not be started.")}</p>}
      {interviewPrepError && <p role="alert" className="mt-3 text-xs text-red-400">{apiErrorMessage(interviewPrepErrorDetail, "Interview preparation status could not be loaded.")}</p>}
      {savedMutation.isError && <p role="alert" className="mt-3 text-xs text-red-400">
        {apiErrorMessage(savedMutation.error, "Could not update saved jobs.")}
      </p>}
      {applicationMutation.isError && <p role="alert" className="mt-3 text-xs text-red-400">
        {apiErrorMessage(applicationMutation.error, "Could not create the application record.")}
      </p>}
      {showDetails && <div className="mt-3 rounded-lg border border-ink-700 bg-ink-800 p-3">
        {detailsLoading && <p className="text-xs text-mist-300">Loading job details…</p>}
        {detailsError && <p className="text-xs text-red-400" role="alert">{apiErrorMessage(detailsErrorDetail, "Job details could not be loaded.")}</p>}
        {details && <>
          <p className="whitespace-pre-wrap text-sm text-mist-200">{details.description}</p>
          <p className="mt-2 text-xs text-mist-400">Source: {details.source}</p>
        </>}
      </div>}

      {showPrediction && (
        <div className="mt-3 rounded-lg border border-ink-700 bg-ink-800 p-3">
          {predictionLoading && <p className="text-xs text-mist-300">Calculating…</p>}
          {predictionError && <p className="text-xs text-red-400" role="alert">{apiErrorMessage(predictionError, "Prediction could not be calculated.")}</p>}
          {prediction && (
            <>
              <div className="grid grid-cols-4 gap-2 mb-2 text-center">
                <div>
                  <p className="text-xs text-mist-300">Interview</p>
                  <p className="text-sm font-semibold text-signal-400">{prediction.interviewProbabilityPct}%</p>
                </div>
                <div>
                  <p className="text-xs text-mist-300">Response</p>
                  <p className="text-sm font-semibold">{prediction.responseProbabilityPct}%</p>
                </div>
                <div>
                  <p className="text-xs text-mist-300">Difficulty</p>
                  <p className="text-sm font-semibold">{prediction.difficultyScore}/100</p>
                </div>
                <div>
                  <p className="text-xs text-mist-300">Timeline</p>
                  <p className="text-sm font-semibold">
                    {prediction.expectedResponseDays != null ? `~${prediction.expectedResponseDays}d` : "—"}
                  </p>
                </div>
              </div>
              <p className="text-xs text-mist-300 italic mb-2">
                {prediction.confidenceNote} (confidence: {prediction.confidencePct}%)
              </p>
              <ul className="text-xs space-y-1">
                {prediction.recommendations.map((rec, i) => (
                  <li key={i} className="text-mist-100">• {rec}</li>
                ))}
              </ul>
            </>
          )}
        </div>
      )}

      {coverLetter && coverLetter.status !== "PENDING" && (
        <div className="mt-3 rounded-lg border border-ink-700 bg-ink-800 p-3">
          {coverLetter.status === "FAILED" ? (
            <p className="text-xs text-red-500">Generation failed: {coverLetter.error}</p>
          ) : (
            <>
              <p className="text-xs text-mist-100 whitespace-pre-wrap mb-2">{coverLetter.content}</p>
              {coverLetter.pdfDownloadUrl ? (
                <a href={coverLetter.pdfDownloadUrl} className="text-xs text-signal-400 hover:text-signal-500">
                  Download PDF →
                </a>
              ) : (
                <p className="text-xs text-mist-300 italic">
                  PDF unavailable on this machine (Tectonic not found) — text content above still works.
                </p>
              )}
            </>
          )}
        </div>
      )}

      {interviewPrep && interviewPrep.status !== "PENDING" && (
        <div className="mt-3 rounded-lg border border-ink-700 bg-ink-800 p-3">
          {interviewPrep.status === "FAILED" ? (
            <p className="text-xs text-red-500">Generation failed: {interviewPrep.error}</p>
          ) : (
            <ul className="space-y-2">
              {interviewPrep.questions.map((q, i) => (
                <li key={i} className="text-xs">
                  <span className={`inline-block rounded px-1.5 py-0.5 mr-1.5 text-[10px] font-semibold ${
                    q.category === "TECHNICAL" ? "bg-signal-400/20 text-signal-400" : "bg-ink-700 text-mist-300"
                  }`}>
                    {q.category}
                  </span>
                  <span className="text-mist-100">{q.question}</span>
                  <p className="text-mist-300 italic mt-0.5 ml-1">{q.tip}</p>
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
    </div>
  );
}

export default function Jobs() {
  const [search, setSearch] = useState("");
  const [priorityFilter, setPriorityFilter] = useState("");
  const [savedOnly, setSavedOnly] = useState(false);
  const [includeLowAts, setIncludeLowAts] = useState(false);
  const [sort, setSort] = useState<"newest" | "company" | "title">("newest");
  const [currentPage, setCurrentPage] = useState(0);
  const queryClient = useQueryClient();

  const { data: jobsPage, isLoading, isError, error, refetch } = useQuery({
    queryKey: ["job-catalog", search, priorityFilter, savedOnly, includeLowAts, sort, currentPage],
    queryFn: () => fetchJobCatalog({
      search: search.trim() || undefined,
      priority: priorityFilter || undefined,
      savedOnly,
      minAtsScore: includeLowAts ? 0 : 50,
      sort,
      direction: sort === "newest" ? "desc" : "asc",
      page: currentPage,
      size: 10,
    }),
  });
  const { data: applications = [], isError: applicationsError, error: applicationsErrorDetail } = useQuery({
    queryKey: ["applications"],
    queryFn: fetchApplications,
  });
  const trackedJobIds = new Set(applications.map((application) => application.jobId));

  const rescoreMutation = useMutation({
    mutationFn: rescoreJobs,
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["job-catalog"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
        queryClient.invalidateQueries({ queryKey: ["career-os-overview"] }),
      ]);
    },
  });

  return (
    <div className="min-h-screen bg-ink-950 text-mist-100">
      <main className="px-6 py-10 max-w-5xl mx-auto">
        <div className="flex items-center justify-between mb-6">
          <div>
            <h1 className="font-display text-2xl font-semibold">Jobs</h1>
            <p className="mt-1 text-sm text-mist-300">ATS 50+ matches, preliminary estimates and jobs awaiting scoring are shown by default. Preliminary scores use only recognized skill evidence and cannot authorize Beast Mode. Contextual scores are refined when AI is available.</p>
          </div>
          <div className="flex items-center gap-2">
          <Link to="/discovery" className="rounded-lg bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950 hover:bg-signal-500">
            Add job sources
          </Link>
          <button
            onClick={() => rescoreMutation.mutate()}
            disabled={rescoreMutation.isPending}
            className="rounded-lg border border-ink-700 bg-ink-900 px-4 py-2 text-sm font-medium hover:bg-ink-800 disabled:opacity-60"
          >
            {rescoreMutation.isPending ? "Scoring…" : "Rescore with context"}
          </button>
          </div>
        </div>

        {rescoreMutation.isSuccess && <p className="mb-4 text-sm text-mist-300">
          Scored {rescoreMutation.data.scored} job(s) against your active master resume.
        </p>}
        {rescoreMutation.isError && <p role="alert" className="mb-4 text-sm text-red-400">
          {apiErrorMessage(rescoreMutation.error, "Could not score jobs. Existing jobs are still available below.")}
        </p>}

        <LinkedInJobImport />

        <div className="mb-6 grid gap-3 rounded-xl border border-ink-700 bg-ink-900 p-4 sm:grid-cols-2 lg:grid-cols-4">
          <label className="space-y-1 text-xs text-mist-300">
            Search jobs
            <input aria-label="Search jobs" value={search} onChange={(event) => {
              setSearch(event.target.value);
              setCurrentPage(0);
            }} placeholder="Title, company, or location" className="w-full rounded border border-ink-700 bg-ink-950 px-3 py-2 text-sm text-mist-100" />
          </label>
          <label className="space-y-1 text-xs text-mist-300">
            ATS score
            <select aria-label="Filter by ATS score" value={priorityFilter} onChange={(event) => {
              setPriorityFilter(event.target.value);
              setCurrentPage(0);
            }} className="w-full rounded border border-ink-700 bg-ink-950 px-3 py-2 text-sm text-mist-100">
              <option value="">All jobs</option>
              <option value="GREEN">Strong match</option>
              <option value="YELLOW">Possible match</option>
              <option value="RED">Low match</option>
            </select>
          </label>
          <label className="space-y-1 text-xs text-mist-300">
            Sort by
            <select aria-label="Sort jobs" value={sort} onChange={(event) => {
              setSort(event.target.value as "newest" | "company" | "title");
              setCurrentPage(0);
            }} className="w-full rounded border border-ink-700 bg-ink-950 px-3 py-2 text-sm text-mist-100">
              <option value="newest">Newest first</option>
              <option value="company">Company name</option>
              <option value="title">Job title</option>
            </select>
          </label>
          <label className="flex items-center gap-2 self-end pb-2 text-sm text-mist-200">
            <input type="checkbox" checked={savedOnly} onChange={(event) => {
              setSavedOnly(event.target.checked);
              setCurrentPage(0);
            }} />
            Show saved jobs only
          </label>
          <label className="flex items-center gap-2 self-end pb-2 text-sm text-mist-200">
            <input type="checkbox" checked={includeLowAts} onChange={(event) => {
              setIncludeLowAts(event.target.checked);
              setCurrentPage(0);
            }} />
            Include jobs below ATS 50
          </label>
        </div>

        {isLoading && <p className="text-mist-300 text-sm">Loading jobs…</p>}
        {isError && <div role="alert" className="mb-4 text-sm text-red-400"><p>{apiErrorMessage(error, "Could not load jobs.")}</p><button type="button" onClick={() => refetch()} className="mt-1 underline">Retry</button></div>}
        {applicationsError && <p role="alert" className="mb-4 text-sm text-amber-400">
          {apiErrorMessage(applicationsErrorDetail, "Application tracking status could not be loaded. Job browsing is still available.")}
        </p>}
        {rescoreMutation.isSuccess && rescoreMutation.data.scored === 0 && (
          <p className="mb-4 text-sm text-amber-300">Scoring requires an active master resume and at least one job in your catalog.</p>
        )}

        {!isLoading && !isError && jobsPage?.content.length === 0 && (
          <div className="rounded-xl border border-ink-700 bg-ink-900 p-6 text-sm text-mist-300">
            {savedOnly || search || priorityFilter ? "No jobs match these filters." : includeLowAts ? "No jobs match your saved target roles yet. Check your discovery sources." : "No scored jobs meet ATS 50 yet. Include lower scores to see more, or review your target roles and discovery sources."}
            {!savedOnly && !search && !priorityFilter && !includeLowAts && <p className="mt-3"><Link to="/discovery" className="text-signal-400 hover:text-signal-300">Set up job discovery →</Link></p>}
            {(search || priorityFilter || savedOnly) && <button onClick={() => {
              setSearch("");
              setPriorityFilter("");
              setSavedOnly(false);
              setIncludeLowAts(false);
              setCurrentPage(0);
            }} className="mt-3 text-signal-400 hover:text-signal-300">Clear filters</button>}
          </div>
        )}

        <div className="space-y-3">
          {jobsPage?.content.map((job) => (
            <JobCard key={job.jobId} job={job} tracked={trackedJobIds.has(job.jobId)} trackingDataAvailable={!applicationsError} />
          ))}
        </div>

        {jobsPage && jobsPage.totalElements > 0 && <div className="mt-6 flex items-center justify-between text-sm text-mist-300">
          <span>{jobsPage.totalElements} job(s) · Page {jobsPage.number + 1} of {Math.max(jobsPage.totalPages, 1)}</span>
          <div className="flex gap-2">
            <button onClick={() => setCurrentPage((page) => page - 1)} disabled={jobsPage.first}
              className="rounded border border-ink-700 px-3 py-1.5 disabled:opacity-40">Previous</button>
            <button onClick={() => setCurrentPage((page) => page + 1)} disabled={jobsPage.last}
              className="rounded border border-ink-700 px-3 py-1.5 disabled:opacity-40">Next</button>
          </div>
        </div>}
      </main>
    </div>
  );
}
