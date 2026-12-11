import { fetchJobDetails } from "../api/jobs";
import { isLinkedInApplication } from "../api/linkedinJobs";
import { useState } from "react";
import { Link } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  ApplicationItem,
  fetchApplications,
  fetchFollowUpDrafts,
  fetchApplicationWorkflow,
  fetchTimeline,
  sendFollowUp,
  updateStage,
  setFollowUpRecipient,
  fetchRecruiterReplies,
  STAGES,
} from "../api/applications";
import { fetchContacts, generateReferralDraft, sendReferral, fetchReferralsForApplication } from "../api/referrals";
import { apiErrorMessage } from "../api/errors";

const STAGE_LABELS: Record<string, string> = {
  PREPARED: "Prepared — not submitted", APPLIED: "Applied", OA: "OA", ASSIGNMENT: "Assignment", HR_ROUND: "HR",
  TECHNICAL: "Technical", MANAGER_ROUND: "Manager", OFFER: "Offer",
  REJECTED: "Rejected", GHOSTED: "Ghosted",
};

function ApplicationDetail({ app, onClose }: { app: ApplicationItem; onClose: () => void }) {
  const client = useQueryClient();
  const job = useQuery({
    queryKey: ["job-detail", app.jobId],
    queryFn: () => fetchJobDetails(app.jobId),
  });
  const linkedinUrl = job.data && isLinkedInApplication(job.data.applyUrl) ? job.data.applyUrl : null;
  const markSubmitted = useMutation({
    mutationFn: () => updateStage(app.id, "APPLIED", "User confirmed submission on LinkedIn."),
    onSuccess: async () => {
      await Promise.all([
        client.invalidateQueries({ queryKey: ["applications"] }),
        client.invalidateQueries({ queryKey: ["timeline", app.id] }),
        client.invalidateQueries({ queryKey: ["dashboard"] }),
        client.invalidateQueries({ queryKey: ["job-catalog"] }),
        client.invalidateQueries({ queryKey: ["career-os-overview"] }),
      ]);
      onClose();
    },
  });
  const queryClient = useQueryClient();
  const [sendingDraftId, setSendingDraftId] = useState<string | null>(null);
  const [toEmail, setToEmail] = useState(app.followupEmail ?? "");
  const [subject, setSubject] = useState("");
  const [body, setBody] = useState("");

  const [selectedContactId, setSelectedContactId] = useState("");
  const [referralDraftId, setReferralDraftId] = useState<string | null>(null);
  const [referralSubject, setReferralSubject] = useState("");
  const [referralBody, setReferralBody] = useState("");
  const [referralSendStatus, setReferralSendStatus] = useState<string | null>(null);

  const { data: contacts, isError: contactsError, error: contactsErrorDetail } = useQuery({
    queryKey: ["contacts", app.company],
    queryFn: () => fetchContacts(app.company),
  });

  const { data: referrals, isError: referralsError, error: referralsErrorDetail } = useQuery({
    queryKey: ["referrals", app.id],
    queryFn: () => fetchReferralsForApplication(app.id),
    refetchInterval:5000,
  });

  const draftReferralMutation = useMutation({
    mutationFn: () => generateReferralDraft({ contactId: selectedContactId, jobId: app.jobId, applicationId: app.id }),
    onSuccess: (draft) => {
      setReferralDraftId(draft.id);
      setReferralSendStatus(null);
      setReferralSubject(draft.subject);
      setReferralBody(draft.body);
    },
  });

  const sendReferralMutation = useMutation({
    mutationFn: () => sendReferral(referralDraftId!, { subject: referralSubject, body: referralBody }),
    onSuccess: async (result) => {
      setReferralSendStatus(result.status);
      if (result.status !== "FAILED") setReferralDraftId(null);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["referrals", app.id] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
        queryClient.invalidateQueries({ queryKey: ["contacts"] }),
      ]);
    },
  });

  const { data: recruiterReplies } = useQuery({
    queryKey: ["recruiter-replies"], queryFn: fetchRecruiterReplies,
  });

  const workflow=useQuery({queryKey:["application-workflow",app.id],queryFn:()=>fetchApplicationWorkflow(app.id),refetchInterval:3000,retry:false});
  const { data: timeline } = useQuery({
    queryKey: ["timeline", app.id],
    queryFn: () => fetchTimeline(app.id),
    refetchInterval:5000,
  });

  const { data: drafts } = useQuery({
    queryKey: ["followup-drafts", app.id],
    queryFn: () => fetchFollowUpDrafts(app.id),
  });

  const recipientMutation = useMutation({
    mutationFn: () => setFollowUpRecipient(app.id, toEmail),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["applications"] }),
  });

  const sendMutation = useMutation({
    mutationFn: () => sendFollowUp(app.id, { toEmail, subject, body }),
    onSuccess: async () => {
      setSendingDraftId(null);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["timeline", app.id] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
      ]);
    },
  });

  function openDraft(draftId: string, draftSubject: string, draftBody: string) {
    setSendingDraftId(draftId);
    setSubject(draftSubject);
    setBody(draftBody);
  }

  return (
    <div className="fixed inset-0 bg-black/50 flex justify-end z-50">
      <div className="w-full max-w-md bg-ink-900 border-l border-ink-700 h-full overflow-y-auto p-6">
        <div className="flex items-start justify-between mb-4">
          <div>
            <h2 className="font-display text-lg font-semibold">{app.jobTitle}</h2>
            <p className="text-sm text-mist-300">{app.company}</p>
          </div>
          <button onClick={onClose} className="text-mist-300 hover:text-mist-100">✕</button>
        </div>

        <div className="mb-5 rounded-lg border border-ink-700 p-4 space-y-2">
          <h3 className="text-sm font-semibold">Application workflow</h3>
          {linkedinUrl && app.stage === "PREPARED" && (
            <div className="flex flex-wrap gap-3 text-sm">
              <a href={linkedinUrl} target="_blank" rel="noreferrer" className="text-signal-400 underline">Open LinkedIn posting</a>
              <Link to={`/tailor/${app.jobId}`} className="text-signal-400 underline">Application materials</Link>
              <button type="button" disabled={markSubmitted.isPending} className="rounded border border-ink-700 px-2 py-1"
                onClick={() => markSubmitted.mutate()}>I submitted on LinkedIn</button>
              {markSubmitted.isError && <p role="alert" className="text-red-400">{apiErrorMessage(markSubmitted.error, "Could not record submission.")}</p>}
            </div>
          )}
          <p className="text-xs text-mist-300">Tracker: {app.stage==="PREPARED"?"Prepared, not submitted":app.stage}</p>
          {workflow.isError?<p className="text-xs text-amber-300">Workflow status unavailable. <button className="underline" onClick={()=>workflow.refetch()}>Retry</button></p>:workflow.data?<><p className={workflow.data.state==="REVIEW"?"text-xs text-amber-300":"text-xs text-mist-200"}>Outreach: {workflow.data.state}{workflow.data.outcome?" — "+workflow.data.outcome.replace(/_/g," "):""}</p><p className="text-xs text-mist-400">Updated {new Date(workflow.data.updatedAt).toLocaleString()}</p></>:<p className="text-xs text-mist-300">{workflow.isLoading?"Checking post-application task...":"No separate outreach task recorded. See the referral and application timeline below."}</p>}
          <p className="text-xs text-mist-300">Follow-ups: {timeline?.some(e=>e.eventType==="RECRUITER_REPLY_RECEIVED")?"Stopped: recruiter reply recorded.":app.stage==="APPLIED"?"Eligible after 3, 7 and 14 days of inactivity; auto-send requires a saved recipient and permission.":"Depends on application stage."}</p>
        </div>
        <div className="mb-5 rounded-lg border border-ink-700 bg-ink-800 p-3 space-y-2">
          <label className="block text-xs text-mist-300">Follow-up recipient (save to enable automatic follow-ups)</label>
          <div className="flex gap-2">
            <input value={toEmail} onChange={(e) => setToEmail(e.target.value)} placeholder="recruiter@company.com" type="email" className="min-w-0 flex-1 rounded border border-ink-700 bg-ink-900 px-2 py-1.5 text-sm" />
            <button onClick={() => recipientMutation.mutate()} disabled={!toEmail || recipientMutation.isPending} className="rounded bg-signal-400 px-3 py-1.5 text-xs font-semibold text-ink-950 disabled:opacity-50">Save</button>
          </div>
          {recipientMutation.isSuccess && <p className="text-xs text-green-400">Recipient saved.</p>}
          {recipientMutation.isError && <p className="text-xs text-red-400" role="alert">{apiErrorMessage(recipientMutation.error, "Recipient could not be saved.")}</p>}
        </div>

        {drafts && drafts.length > 0 && (
          <div className="mb-6 rounded-lg border border-signal-400/30 bg-signal-400/5 p-4">
            <p className="text-xs uppercase tracking-wide text-signal-400 mb-2">Follow-up ready</p>
            {drafts.map((d) => (
              <div key={d.id} className="mb-2">
                <p className="text-sm font-medium">{String(d.payload.subject)}</p>
                <button
                  onClick={() => openDraft(d.id, String(d.payload.subject), String(d.payload.body))}
                  className="text-xs text-signal-400 hover:text-signal-500"
                >
                  Review & send →
                </button>
              </div>
            ))}
          </div>
        )}

        {sendingDraftId && (
          <div className="mb-6 rounded-lg border border-ink-700 bg-ink-800 p-4 space-y-2">
            <input
              value={toEmail}
              onChange={(e) => setToEmail(e.target.value)}
              placeholder="Recipient email"
              className="w-full rounded border border-ink-700 bg-ink-900 px-2 py-1.5 text-sm"
            />
            <input
              value={subject}
              onChange={(e) => setSubject(e.target.value)}
              className="w-full rounded border border-ink-700 bg-ink-900 px-2 py-1.5 text-sm"
            />
            <textarea
              value={body}
              onChange={(e) => setBody(e.target.value)}
              rows={5}
              className="w-full rounded border border-ink-700 bg-ink-900 px-2 py-1.5 text-sm"
            />
            <button
              onClick={() => sendMutation.mutate()}
              disabled={sendMutation.isPending || !toEmail}
              className="rounded bg-signal-400 px-3 py-1.5 text-xs font-semibold text-ink-950 hover:bg-signal-500 disabled:opacity-60"
            >
              {sendMutation.isPending ? "Sending…" : "Send email"}
            </button>
            {sendMutation.isError && <p className="text-xs text-red-400" role="alert">{apiErrorMessage(sendMutation.error, "The follow-up could not be sent. Review the recipient and try again.")}</p>}
          </div>
        )}

        <div className="mb-6 rounded-lg border border-ink-700 bg-ink-800 p-4">
          <p className="text-xs uppercase tracking-wide text-mist-300 mb-2">Request a referral</p>
          {contactsError && <p className="mb-2 text-xs text-red-400" role="alert">{apiErrorMessage(contactsErrorDetail, "Contacts for this company could not be loaded.")}</p>}
          {referralsError && <p className="mb-2 text-xs text-red-400" role="alert">{apiErrorMessage(referralsErrorDetail, "Referral history could not be loaded.")}</p>}
          {draftReferralMutation.isError && <p className="mb-2 text-xs text-red-400" role="alert">{apiErrorMessage(draftReferralMutation.error, "A referral draft could not be generated.")}</p>}
          {sendReferralMutation.isError && <p className="mb-2 text-xs text-red-400" role="alert">{apiErrorMessage(sendReferralMutation.error, "The referral could not be sent.")}</p>}
          {referrals && referrals.length > 0 && (
            <ul className="mb-3 space-y-1">
              {referrals.map((r) => (
                <li key={r.id} className="text-xs text-mist-300">
                  {r.contactName}: <span className="text-mist-100">{r.status}</span>
                  {r.openedAt ? " · opened" : ""}
                </li>
              ))}
            </ul>
          )}
          {!referralDraftId ? (
            <div className="flex gap-2">
              <select
                value={selectedContactId}
                onChange={(e) => setSelectedContactId(e.target.value)}
                className="flex-1 rounded border border-ink-700 bg-ink-900 px-2 py-1.5 text-xs"
              >
                <option value="">Select a contact at {app.company}…</option>
                {contacts?.map((c) => (
                  <option key={c.id} value={c.id} disabled={!c.email}>
                    {c.name} ({c.role ?? "employee"}{c.email ? "" : " · no email on file"})
                  </option>
                ))}
              </select>
              <button
                onClick={() => draftReferralMutation.mutate()}
                disabled={!selectedContactId || draftReferralMutation.isPending}
                className="rounded bg-signal-400 px-3 py-1.5 text-xs font-semibold text-ink-950 hover:bg-signal-500 disabled:opacity-60"
              >
                {draftReferralMutation.isPending ? "Drafting…" : "Draft"}
              </button>
            </div>
          ) : (
            <div className="space-y-2">
              <input
                value={referralSubject}
                onChange={(e) => setReferralSubject(e.target.value)}
                className="w-full rounded border border-ink-700 bg-ink-900 px-2 py-1.5 text-sm"
              />
              <textarea
                value={referralBody}
                onChange={(e) => setReferralBody(e.target.value)}
                rows={5}
                className="w-full rounded border border-ink-700 bg-ink-900 px-2 py-1.5 text-sm"
              />
              <div className="flex gap-2">
                <button
                  onClick={() => sendReferralMutation.mutate()}
                  disabled={sendReferralMutation.isPending}
                  className="rounded bg-signal-400 px-3 py-1.5 text-xs font-semibold text-ink-950 hover:bg-signal-500 disabled:opacity-60"
                >
                  {sendReferralMutation.isPending ? "Sending…" : "Send"}
                </button>
                <button
                  onClick={() => { setReferralDraftId(null); setReferralSendStatus(null); }}
                  className="rounded border border-ink-700 px-3 py-1.5 text-xs text-mist-300 hover:text-mist-100"
                >
                  Discard
                </button>
              </div>
            </div>
          )}
          {(!contacts || contacts.length === 0) && (
            <p className="mt-2 text-xs text-mist-300">
              No contacts at {app.company} yet. <Link to="/contacts" className="text-signal-400 hover:text-signal-500">Add one →</Link>
            </p>
          )}
          {contacts && contacts.length > 0 && !contacts.some((contact) => Boolean(contact.email)) && (
            <p className="mt-2 text-xs text-mist-300">
              These contacts do not have an email address yet. Add an address in <Link to="/contacts" className="text-signal-400 hover:text-signal-500">Contacts</Link> before drafting a referral.
            </p>
          )}
        </div>

        {sendMutation.isSuccess && <p className="mb-3 text-xs text-green-400" role="status">Follow-up message sent.</p>}
        {sendReferralMutation.isSuccess && referralSendStatus === "FAILED" && (
          <p className="mb-3 text-xs text-red-400" role="alert">
            The referral email was not sent. Your draft is saved; check your mail configuration and retry.
          </p>
        )}
        {sendReferralMutation.isSuccess && referralSendStatus === "SEND_UNCONFIRMED" && (
          <p role="status" className="text-sm text-amber-300">Email acceptance is unconfirmed. Automatic retries are paused to prevent duplicate delivery.</p>
        )}
        {sendReferralMutation.isSuccess && referralSendStatus && referralSendStatus !== "SEND_UNCONFIRMED" && referralSendStatus !== "FAILED" && (
          <p className="mb-3 text-xs text-green-400" role="status">
            {referralSendStatus === "SENT" ? "Referral email sent." : `Referral status: ${referralSendStatus.toLowerCase()}.`}
          </p>
        )}
        {recruiterReplies?.some(reply => reply.applicationId === app.id) && (
          <section className="mb-5">
            <h3 className="text-sm font-semibold text-mist-300 mb-2">Detected replies</h3>
            <div className="space-y-2">
              {recruiterReplies.filter(reply => reply.applicationId === app.id).map(reply => (
                <div key={reply.id} className="rounded border border-signal-400/30 bg-signal-400/5 p-3">
                  <p className="text-xs font-medium">{reply.fromEmail} · {reply.subject ?? "No subject"}</p>
                  <p className="text-xs text-mist-300 mt-1 whitespace-pre-wrap">{reply.body}</p>
                  <p className="text-[11px] text-mist-400 mt-2">{new Date(reply.receivedAt).toLocaleString()}</p>
                </div>
              ))}
            </div>
          </section>
        )}

        <h3 className="text-sm font-semibold text-mist-300 mb-2">Timeline</h3>
        <ul className="space-y-2">
          {timeline?.map((event) => (
            <li key={event.id} className="text-xs text-mist-300 border-l border-ink-700 pl-3">
              <span className="text-mist-100">{event.eventType}</span>
              {" · "}
              {new Date(event.createdAt).toLocaleString()}
            </li>
          ))}
        </ul>
      </div>
    </div>
  );
}

export default function Applications() {
  const queryClient = useQueryClient();
  const [selected, setSelected] = useState<ApplicationItem | null>(null);

  const {
    data: applications,
    isLoading,
    isError,
    error,
    refetch,
  } = useQuery({
    queryKey: ["applications"],
    queryFn: fetchApplications,
  });

  const stageMutation = useMutation({
    mutationFn: ({ id, stage, salaryOffered }: { id: string; stage: string; salaryOffered?: number }) =>
      updateStage(id, stage, undefined, salaryOffered),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["applications"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
        queryClient.invalidateQueries({ queryKey: ["career-os-overview"] }),
      ]);
    },
  });

  function handleStageChange(applicationId: string, newStage: string) {
    if (newStage === "OFFER") {
      const input = window.prompt("What's the offered salary? (optional, leave blank to skip)");
      const parsed = input ? Number(input.replace(/[^0-9.]/g, "")) : undefined;
      stageMutation.mutate({ id: applicationId, stage: newStage, salaryOffered: parsed || undefined });
    } else {
      stageMutation.mutate({ id: applicationId, stage: newStage });
    }
  }

  const grouped = STAGES.map((stage) => ({
    stage,
    items: (applications ?? []).filter((a) => a.stage === stage),
  }));

  return (
    <div className="min-h-screen bg-ink-950 text-mist-100">
      <main className="px-8 py-10">
        <h1 className="font-display text-2xl font-semibold mb-6">Application tracker</h1>

        {isLoading && <p className="text-mist-300 text-sm">Loading applications…</p>}
        {isError && <div className="mb-4 rounded-lg border border-red-500/30 bg-red-500/5 p-3 text-sm" role="alert"><p>{apiErrorMessage(error, "Applications could not be loaded.")}</p><button type="button" onClick={() => refetch()} className="mt-2 text-signal-400 underline">Retry</button></div>}
        {stageMutation.isError && <p className="mb-4 text-sm text-red-400" role="alert">{apiErrorMessage(stageMutation.error, "The application stage could not be updated.")}</p>}
        {!isLoading && !isError && (applications?.length ?? 0) === 0 && <div className="mb-4 rounded-lg border border-ink-700 bg-ink-900 p-5"><p className="text-sm font-medium">No applications yet</p><p className="mt-1 text-sm text-mist-300">Create an application from a job in the Jobs page. It will appear here and stay linked to that job.</p><Link to="/jobs" className="mt-3 inline-block text-sm text-signal-400 hover:text-signal-500">Browse jobs →</Link></div>}

        {!isLoading && !isError && (applications?.length ?? 0) > 0 && <div className="flex gap-4 overflow-x-auto pb-4">
          {grouped.map(({ stage, items }) => (
            <div key={stage} className="min-w-[220px] flex-shrink-0">
              <p className="text-xs uppercase tracking-wide text-mist-300 mb-2">
                {STAGE_LABELS[stage]} ({items.length})
              </p>
              <div className="space-y-2">
                {items.map((app) => (
                  <div
                    key={app.id}
                    onClick={() => setSelected(app)}
                    className="cursor-pointer rounded-lg border border-ink-700 bg-ink-900 p-3 hover:border-signal-400/50"
                  >
                    <p className="text-sm font-medium">{app.jobTitle}</p>
                    <p className="text-xs text-mist-300">{app.company}</p>
                    {app.salaryOffered != null && (
                      <p className="text-xs text-signal-400 font-medium mt-0.5">
                        ${app.salaryOffered.toLocaleString()}
                      </p>
                    )}
                    <select
                      value={app.stage}
                      onClick={(e) => e.stopPropagation()}
                      onChange={(e) => handleStageChange(app.id, e.target.value)}
                      disabled={stageMutation.isPending}
                      className="mt-2 w-full rounded border border-ink-700 bg-ink-800 px-1.5 py-1 text-xs"
                    >
                      {STAGES.map((s) => (
                        <option key={s} value={s}>{STAGE_LABELS[s]}</option>
                      ))}
                    </select>
                  </div>
                ))}
              </div>
            </div>
          ))}
        </div>}
      </main>

      {selected && <ApplicationDetail app={selected} onClose={() => setSelected(null)} />}
    </div>
  );
}
