import { useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { useMutation } from "@tanstack/react-query";
import {
  discardCopilotSession,
  getCopilotSession,
  interactWithCopilotSession,
  startProfileResumeSync,
  uploadProfileResume,
  type BrowserInteraction,
  type CopilotSession,
} from "../api/copilot";
import { apiErrorMessage } from "../api/errors";

export default function ProfileResumeSync() {
  const [params] = useSearchParams();
  const resumeId = params.get("resumeId") ?? "";
  const [platform, setPlatform] = useState<"NAUKRI" | "WELLFOUND">("NAUKRI");
  const [profileUrl, setProfileUrl] = useState("");
  const [browserInput, setBrowserInput] = useState("");
  const [session, setSession] = useState<CopilotSession | null>(null);
  const updateSession = (updated: CopilotSession) => { setSession(updated); setBrowserInput(""); };

  const startMutation = useMutation({
    mutationFn: () => startProfileResumeSync(resumeId, platform, profileUrl),
    onSuccess: updateSession,
  });
  const refreshMutation = useMutation({ mutationFn: () => getCopilotSession(session!.id), onSuccess: updateSession });
  const interactionMutation = useMutation({
    mutationFn: (action: BrowserInteraction) => interactWithCopilotSession(session!.id, action),
    onSuccess: updateSession,
  });
  const uploadMutation = useMutation({ mutationFn: () => uploadProfileResume(session!.id), onSuccess: updateSession });
  const discardMutation = useMutation({ mutationFn: () => discardCopilotSession(session!.id), onSuccess: () => setSession(null) });
  const actionError = startMutation.error ?? refreshMutation.error ?? interactionMutation.error ?? uploadMutation.error ?? discardMutation.error;

  const sendInput = () => {
    if (browserInput.trim()) interactionMutation.mutate({ action: "type", text: browserInput });
  };
  const clickScreenshot = (event: React.MouseEvent<HTMLImageElement>) => {
    if (!session?.screenshotBase64) return;
    const image = event.currentTarget;
    const bounds = image.getBoundingClientRect();
    const scaleX = image.naturalWidth / bounds.width;
    const scaleY = image.naturalHeight / bounds.height;
    interactionMutation.mutate({ action: "click", x: (event.clientX - bounds.left) * scaleX, y: (event.clientY - bounds.top) * scaleY });
  };

  if (!resumeId) {
    return <main className="mx-auto max-w-2xl px-6 py-10 text-mist-100"><h1 className="font-display text-2xl font-semibold">Choose a tailored resume first</h1><p className="mt-2 text-sm text-mist-300">Open a tailored resume and use “Sync to Naukri or Wellfound”.</p><Link to="/jobs" className="mt-5 inline-block text-sm text-signal-400 hover:underline">Back to jobs</Link></main>;
  }

  return (
    <div className="min-h-screen bg-ink-950 text-mist-100">
      <main className="mx-auto max-w-4xl px-4 py-8 sm:px-6">
        <div className="mb-6 flex items-start justify-between gap-4"><div><h1 className="font-display text-2xl font-semibold">Profile resume sync</h1><p className="mt-2 max-w-2xl text-sm text-mist-300">Attach this tailored PDF to your Naukri or Wellfound profile. JobOS never stores your platform password or verification code, and it never bypasses CAPTCHA or MFA.</p></div><Link to="/jobs" className="shrink-0 text-sm text-signal-400 hover:underline">Back to jobs</Link></div>

        {!session && <section className="rounded-lg border border-ink-700 bg-ink-900 p-5"><label className="block text-sm font-medium">Platform<select value={platform} onChange={(event) => setPlatform(event.target.value as "NAUKRI" | "WELLFOUND")} className="mt-2 block w-full rounded-md border border-ink-700 bg-ink-950 px-3 py-2 text-sm"><option value="NAUKRI">Naukri</option><option value="WELLFOUND">Wellfound</option></select></label><label className="mt-4 block text-sm font-medium">Your profile URL<input value={profileUrl} onChange={(event) => setProfileUrl(event.target.value)} placeholder={platform === "NAUKRI" ? "https://www.naukri.com/mnjuser/profile" : "https://wellfound.com/u/your-name"} className="mt-2 block w-full rounded-md border border-ink-700 bg-ink-950 px-3 py-2 text-sm" /></label><button type="button" onClick={() => startMutation.mutate()} disabled={!profileUrl.trim() || startMutation.isPending} className="mt-5 rounded-lg bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950 disabled:opacity-60">{startMutation.isPending ? "Opening secure session…" : "Open profile and attach tailored PDF"}</button></section>}

        {actionError && <div className="mt-4 rounded-lg border border-red-500/30 bg-red-500/10 px-4 py-3 text-sm text-red-300" role="alert">{apiErrorMessage(actionError, "That action could not be completed. Check the current profile page and try again.")}</div>}

        {session && <section className="space-y-4"><div className="rounded-lg border border-ink-700 bg-ink-900 px-4 py-3 text-sm text-mist-300">{session.message ?? "Use the secure browser controls to sign in and open the resume section."}</div>{session.screenshotBase64 && <div><p className="mb-2 text-xs text-mist-300">Click the screenshot to interact with the short-lived profile browser.</p><img src={`data:image/png;base64,${session.screenshotBase64}`} alt="Current profile browser page" onClick={clickScreenshot} className="max-h-[620px] w-full cursor-crosshair rounded-lg border border-ink-700 object-contain" /></div>}<div className="flex flex-wrap gap-2"><input type="password" value={browserInput} onChange={(event) => setBrowserInput(event.target.value)} onKeyDown={(event) => { if (event.key === "Enter") { event.preventDefault(); sendInput(); } }} placeholder="Type password or verification code into browser" className="min-w-[260px] flex-1 rounded-md border border-ink-700 bg-ink-900 px-3 py-2 text-sm" autoComplete="off" /><button type="button" onClick={sendInput} disabled={!browserInput.trim() || interactionMutation.isPending} className="rounded-md border border-ink-700 px-3 py-2 text-sm disabled:opacity-60">Send securely</button><button type="button" onClick={() => interactionMutation.mutate({ action: "key", key: "Tab" })} className="rounded-md border border-ink-700 px-3 py-2 text-sm">Tab</button><button type="button" onClick={() => interactionMutation.mutate({ action: "key", key: "Enter" })} className="rounded-md border border-ink-700 px-3 py-2 text-sm">Enter</button><button type="button" onClick={() => refreshMutation.mutate()} className="rounded-md border border-ink-700 px-3 py-2 text-sm">Refresh</button></div><div className="flex flex-wrap gap-3 border-t border-ink-700 pt-4"><button type="button" onClick={() => uploadMutation.mutate()} disabled={uploadMutation.isPending || interactionMutation.isPending} className="rounded-lg bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950 disabled:opacity-60">{uploadMutation.isPending ? "Attaching tailored PDF…" : "Attach tailored resume"}</button><button type="button" onClick={() => discardMutation.mutate()} className="rounded-lg border border-ink-700 px-4 py-2 text-sm text-mist-300">End secure session</button></div><p className="text-xs text-mist-300">If the portal requires a separate save after attachment, use the platform’s visible Save/Update Profile control. JobOS will not trigger unrelated profile changes or submit data you have not reviewed.</p></section>}
      </main>
    </div>
  );
}
