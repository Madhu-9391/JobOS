import { useState, useEffect } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { deleteAccount, exportAccountData, fetchProfile, updateProfile, type Profile } from "../api/account";
import { useAuth } from "../hooks/useAuth";
import { AiProvidersSection } from "../components/AiProvidersSection";
import { BrowserAgentSection } from "../components/BrowserAgentSection";
import { fetchAutomationPreferences, updateAutomationPreferences, type AutomationPreferences } from "../api/automationPreferences";
import { apiErrorMessage } from "../api/errors";

export default function Settings() {
  const queryClient = useQueryClient();
  const { logout } = useAuth();
  const [password, setPassword] = useState("");
  const [confirmText, setConfirmText] = useState("");
  const [showDeleteForm, setShowDeleteForm] = useState(false);

  const [profile, setProfile] = useState<Profile>({
    phone: "", linkedinUrl: "", githubUrl: "", portfolioUrl: "", workAuthorization: "", noticePeriodDays: null,
  });
  const [automation, setAutomation] = useState<AutomationPreferences>({
    autoDiscoverContacts: false, autoSendReferrals: false, autoSendFollowups: false, autoSubmitApplications: false,
    allowedAutoSubmitDomains: "", companyDomainMappings: "", maxAutoSubmissionsPerDay: 5,
  });

  const {
    data: fetchedProfile,
    isError: profileLoadError,
    error: profileLoadErrorDetail,
    refetch: refetchProfile,
  } = useQuery({ queryKey: ["profile"], queryFn: fetchProfile });
  const {
    data: fetchedAutomation,
    isError: automationLoadError,
    error: automationLoadErrorDetail,
    refetch: refetchAutomation,
  } = useQuery({ queryKey: ["automation-preferences"], queryFn: fetchAutomationPreferences });

  useEffect(() => {
    if (fetchedProfile) setProfile(fetchedProfile);
  }, [fetchedProfile]);
  useEffect(() => {
    if (fetchedAutomation) setAutomation(fetchedAutomation);
  }, [fetchedAutomation]);

  const profileMutation = useMutation({
    mutationFn: () => updateProfile(profile),
    onSuccess: async (updatedProfile) => {
      setProfile(updatedProfile);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["profile"] }),
        queryClient.invalidateQueries({ queryKey: ["career-os-overview"] }),
      ]);
    },
  });

  const automationMutation = useMutation({
    mutationFn: () => updateAutomationPreferences(automation),
    onSuccess: async (updatedPreferences) => {
      setAutomation(updatedPreferences);
      await queryClient.invalidateQueries({ queryKey: ["automation-preferences"] });
    },
  });

  const exportMutation = useMutation({
    mutationFn: exportAccountData,
    onSuccess: (data) => {
      const blob = new Blob([JSON.stringify(data, null, 2)], { type: "application/json" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `jobos-data-export-${new Date().toISOString().slice(0, 10)}.json`;
      a.click();
      URL.revokeObjectURL(url);
    },
  });

  const deleteMutation = useMutation({
    mutationFn: () => deleteAccount(password || undefined),
    onSuccess: () => logout(),
  });

  const canConfirmDelete = confirmText === "DELETE";

  return (
    <div className="min-h-screen bg-ink-950 text-mist-100">
      <main className="px-8 py-10 max-w-xl mx-auto">
        <h1 className="font-display text-2xl font-semibold mb-8">Settings</h1>

        <section className="mb-10">
          <h2 className="text-sm font-semibold text-mist-300 uppercase tracking-wide mb-3">Profile</h2>
          {profileLoadError && <div className="mb-3 rounded-lg border border-red-500/30 bg-red-500/5 p-3 text-sm" role="alert"><p>{apiErrorMessage(profileLoadErrorDetail, "Profile settings could not be loaded.")}</p><button type="button" onClick={() => refetchProfile()} className="mt-2 text-signal-400 underline">Retry</button></div>}
          <p className="text-sm text-mist-300 mb-4">
            Used by the Application Copilot (Module 10) to answer common application questions
            — phone, LinkedIn, GitHub, portfolio, work authorization, and notice period. None
            of this is required, but leaving it blank means the Copilot leaves those fields
            for you to fill in manually during review.
          </p>
          <div className="grid grid-cols-2 gap-3 mb-4">
            <input
              value={profile.phone ?? ""}
              onChange={(e) => setProfile({ ...profile, phone: e.target.value })}
              placeholder="Phone"
              className="rounded border border-ink-700 bg-ink-900 px-3 py-2 text-sm"
            />
            <input
              value={profile.linkedinUrl ?? ""}
              onChange={(e) => setProfile({ ...profile, linkedinUrl: e.target.value })}
              placeholder="LinkedIn URL"
              className="rounded border border-ink-700 bg-ink-900 px-3 py-2 text-sm"
            />
            <input
              value={profile.githubUrl ?? ""}
              onChange={(e) => setProfile({ ...profile, githubUrl: e.target.value })}
              placeholder="GitHub URL"
              className="rounded border border-ink-700 bg-ink-900 px-3 py-2 text-sm"
            />
            <input
              value={profile.portfolioUrl ?? ""}
              onChange={(e) => setProfile({ ...profile, portfolioUrl: e.target.value })}
              placeholder="Portfolio URL"
              className="rounded border border-ink-700 bg-ink-900 px-3 py-2 text-sm"
            />
            <input
              value={profile.workAuthorization ?? ""}
              onChange={(e) => setProfile({ ...profile, workAuthorization: e.target.value })}
              placeholder="Work authorization (e.g. U.S. Citizen)"
              className="rounded border border-ink-700 bg-ink-900 px-3 py-2 text-sm"
            />
            <input
              type="number"
              min={0}
              value={profile.noticePeriodDays ?? ""}
              onChange={(e) => setProfile({ ...profile, noticePeriodDays: e.target.value ? Number(e.target.value) : null })}
              placeholder="Notice period (days)"
              className="rounded border border-ink-700 bg-ink-900 px-3 py-2 text-sm"
            />
          </div>
          <button
            onClick={() => profileMutation.mutate()}
            disabled={profileMutation.isPending}
            className="rounded-lg bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950 hover:bg-signal-500 disabled:opacity-60"
          >
            {profileMutation.isPending ? "Saving…" : "Save profile"}
          </button>
          {profileMutation.isSuccess && <p className="text-xs text-green-400 mt-2" role="status">Profile saved.</p>}
          {profileMutation.isError && <p className="text-xs text-red-400 mt-2" role="alert">{apiErrorMessage(profileMutation.error, "Profile could not be saved.")}</p>}
        </section>

        <BrowserAgentSection />

        <section className="mb-10 rounded-lg border border-ink-700 bg-ink-900 p-5 space-y-4">
          {automationLoadError && <div className="rounded-lg border border-red-500/30 bg-red-500/5 p-3 text-sm" role="alert"><p>{apiErrorMessage(automationLoadErrorDetail, "Automation permissions could not be loaded.")}</p><button type="button" onClick={() => refetchAutomation()} className="mt-2 text-signal-400 underline">Retry</button></div>}
          <div>
            <h2 className="text-sm font-semibold text-mist-100 uppercase tracking-wide mb-2">Beast Mode automation permissions</h2>
            <p className="text-xs text-mist-300">Beast Mode supports end-to-end automation. Each external action is individually opt-in: turn on the actions you authorize. CAPTCHA, MFA, legal declarations, consent and unresolved required questions remain human checkpoints. Settings are loaded from your account before they can be saved.</p>
          </div>
          <label className="flex gap-3 items-start text-sm">
            <input type="checkbox" checked={automation.autoDiscoverContacts} onChange={(e) => setAutomation({ ...automation, autoDiscoverContacts: e.target.checked })} className="mt-1" />
            <span><strong>Automatically discover employees for matching companies</strong><span className="block text-xs text-mist-300">Uses Hunter when the company domain is known from your mapping below or a non-job-board apply URL. API usage may be metered.</span></span>
          </label>
          <label className="flex gap-3 items-start text-sm">
            <input type="checkbox" checked={automation.autoSendReferrals} onChange={(e) => setAutomation({ ...automation, autoSendReferrals: e.target.checked })} className="mt-1" />
            <span><strong>Automatically send referral requests</strong><span className="block text-xs text-mist-300">Only to provider-verified employee emails with at least 90% confidence, discovered with the configured contact provider. Review drafts manually when this is off.</span></span>
          </label>
          <label className="flex gap-3 items-start text-sm">
            <input type="checkbox" checked={automation.autoSendFollowups} onChange={(e) => setAutomation({ ...automation, autoSendFollowups: e.target.checked })} className="mt-1" />
            <span><strong>Automatically send follow-ups</strong><span className="block text-xs text-mist-300">Only for applications where you have explicitly saved a follow-up recipient. Uses the 3/7/14-day inactivity schedule.</span></span>
          </label>
          <label className="flex gap-3 items-start text-sm">
            <input type="checkbox" checked={automation.autoSubmitApplications} onChange={(e) => setAutomation({ ...automation, autoSubmitApplications: e.target.checked })} className="mt-1" />
            <span><strong>Allow Beast Mode to auto-submit supported applications</strong><span className="block text-xs text-mist-300">Only for employer domains you list below, and only when the form is complete without CAPTCHA, MFA, consent or legal declarations requiring your action. This may be restricted by a job site's terms.</span></span>
          </label>
          <div>
            <label className="block text-xs text-mist-300 mb-1">Company email domains (one mapping per line: Company Name=example.com)</label>
            <textarea value={automation.companyDomainMappings} onChange={(e) => setAutomation({ ...automation, companyDomainMappings: e.target.value })} placeholder="Acme=acme.com\nExample Technologies=example.io" rows={3} className="w-full rounded border border-ink-700 bg-ink-800 px-3 py-2 text-sm" />
            <p className="mt-1 text-xs text-mist-400">This is used for email discovery when a job posting is hosted on Greenhouse, Lever, Ashby or Workday.</p>
          </div>
          <div>
            <label className="block text-xs text-mist-300 mb-1">Allowed employer domains (one per line or comma-separated)</label>
            <textarea value={automation.allowedAutoSubmitDomains} onChange={(e) => setAutomation({ ...automation, allowedAutoSubmitDomains: e.target.value })} placeholder="jobs.example.com
careers.company.com" rows={3} className="w-full rounded border border-ink-700 bg-ink-800 px-3 py-2 text-sm" />
          </div>
          <div>
            <label className="block text-xs text-mist-300 mb-1">Maximum Beast Mode automatic submission attempts per day</label>
            <input type="number" min={1} max={25} value={automation.maxAutoSubmissionsPerDay} onChange={(e) => setAutomation({ ...automation, maxAutoSubmissionsPerDay: Math.max(1, Math.min(25, Number(e.target.value))) })} className="w-32 rounded border border-ink-700 bg-ink-800 px-3 py-2 text-sm" />
            <p className="mt-1 text-xs text-mist-400">Attempts awaiting employer-portal confirmation also count toward this safety limit.</p>
          </div>
          <button onClick={() => automationMutation.mutate()} disabled={automationMutation.isPending || !fetchedAutomation || automationLoadError} className="rounded-lg bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950 disabled:opacity-60">{automationMutation.isPending ? "Saving…" : "Save automation permissions"}</button>
          {automationMutation.isSuccess && <p className="text-xs text-green-400" role="status">Automation permissions saved.</p>}
          {automationMutation.isError && <p className="text-xs text-red-400" role="alert">{apiErrorMessage(automationMutation.error, "Automation permissions could not be saved.")}</p>}
        </section>

        <AiProvidersSection />

        <section className="mb-10">
          <h2 className="text-sm font-semibold text-mist-300 uppercase tracking-wide mb-3">Your data</h2>
          <p className="text-sm text-mist-300 mb-4">
            Download everything JobOS has stored about you — profile, master resume, tracked
            applications, and contacts — as a JSON file.
          </p>
          <button
            onClick={() => exportMutation.mutate()}
            disabled={exportMutation.isPending}
            className="rounded-lg border border-ink-700 px-4 py-2 text-sm font-medium hover:bg-ink-800 disabled:opacity-60"
          >
            {exportMutation.isPending ? "Preparing export…" : "Export my data"}
          </button>
          {exportMutation.isSuccess && (
            <p className="text-xs text-green-400 mt-2" role="status">Your data export was downloaded.</p>
          )}
          {exportMutation.isError && <p className="text-xs text-red-400 mt-2" role="alert">{apiErrorMessage(exportMutation.error, "Your data export could not be created.")}</p>}
        </section>

        <section className="rounded-lg border border-red-500/30 bg-red-500/5 p-5">
          <h2 className="text-sm font-semibold text-red-500 uppercase tracking-wide mb-3">Danger zone</h2>

          {!showDeleteForm ? (
            <>
              <p className="text-sm text-mist-300 mb-4">
                Deleting your account signs you out everywhere and disables login. Your data
                isn't wiped from the database immediately — export it first if you want a copy.
              </p>
              <button
                onClick={() => setShowDeleteForm(true)}
                className="rounded-lg border border-red-500/40 text-red-500 px-4 py-2 text-sm font-medium hover:bg-red-500/10"
              >
                Delete account
              </button>
            </>
          ) : (
            <div className="space-y-3">
              <div>
                <label className="block text-xs text-mist-300 mb-1.5">
                  Confirm your password
                </label>
                <input
                  type="password"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="Required for password-based accounts"
                  className="w-full rounded border border-ink-700 bg-ink-900 px-3 py-2 text-sm"
                />
              </div>
              <div>
                <label className="block text-xs text-mist-300 mb-1.5">
                  Type <span className="font-mono text-red-500">DELETE</span> to confirm
                </label>
                <input
                  value={confirmText}
                  onChange={(e) => setConfirmText(e.target.value)}
                  className="w-full rounded border border-ink-700 bg-ink-900 px-3 py-2 text-sm"
                />
              </div>

              {deleteMutation.isError && (
                <p className="text-xs text-red-500" role="alert">
                  {apiErrorMessage(deleteMutation.error, "Account deletion failed. Check your password and try again.")}
                </p>
              )}

              <div className="flex gap-2">
                <button
                  onClick={() => deleteMutation.mutate()}
                  disabled={!canConfirmDelete || deleteMutation.isPending}
                  className="rounded-lg bg-red-500 px-4 py-2 text-sm font-semibold text-white hover:bg-red-600 disabled:opacity-40"
                >
                  {deleteMutation.isPending ? "Deleting…" : "Permanently delete my account"}
                </button>
                <button
                  onClick={() => setShowDeleteForm(false)}
                  className="rounded-lg border border-ink-700 px-4 py-2 text-sm text-mist-300 hover:bg-ink-800"
                >
                  Cancel
                </button>
              </div>
            </div>
          )}
        </section>
      </main>
    </div>
  );
}
