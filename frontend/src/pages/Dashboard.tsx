import { useQuery, useMutation } from "@tanstack/react-query";
import {
  ResponsiveContainer, LineChart, Line, XAxis, YAxis, Tooltip, CartesianGrid,
  BarChart, Bar,
} from "recharts";
import { useAuthStore } from "../store/authStore";
import { resendVerificationRequest } from "../api/auth";
import { fetchDashboard } from "../api/analytics";

const STAGE_ORDER = ["PREPARED", "APPLIED", "OA", "ASSIGNMENT", "HR_ROUND", "TECHNICAL", "MANAGER_ROUND", "OFFER", "REJECTED", "GHOSTED"];
const STAGE_LABELS: Record<string, string> = {
  PREPARED: "Prepared", APPLIED: "Applied", OA: "OA", ASSIGNMENT: "Assignment", HR_ROUND: "HR",
  TECHNICAL: "Technical", MANAGER_ROUND: "Manager", OFFER: "Offer",
  REJECTED: "Rejected", GHOSTED: "Ghosted",
};

function StatCard({ label, value }: { label: string; value: string | number }) {
  return (
    <div className="rounded-lg border border-ink-700 bg-ink-900 p-4">
      <p className="text-xs uppercase tracking-wide text-mist-300 mb-1">{label}</p>
      <p className="font-display text-2xl font-semibold text-mist-100">{value}</p>
    </div>
  );
}

export default function Dashboard() {
  const user = useAuthStore((s) => s.user);
  const resendMutation = useMutation({ mutationFn: resendVerificationRequest });
  const { data, isLoading, isError, error, refetch, isFetching } = useQuery({ queryKey: ["dashboard"], queryFn: fetchDashboard });

  const funnelData = STAGE_ORDER.map((stage) => ({
    stage: STAGE_LABELS[stage],
    count: data?.applicationsByStage[stage] ?? 0,
  }));

  return (
    <div className="min-h-screen bg-ink-950 text-mist-100">
      <main className="px-8 py-10 max-w-4xl mx-auto">
        <h1 className="font-display text-2xl font-semibold mb-1">
          Welcome back, {user?.fullName?.split(" ")[0]}.
        </h1>
        <p className="text-mist-300 text-sm mb-8">Here's how your search is going.</p>

        {user && !user.emailVerified && (
          <div className="flex items-center justify-between rounded-lg border border-yellow-500/30 bg-yellow-500/10 px-4 py-3 mb-8">
            <p className="text-sm text-yellow-500">
              Verify your email to secure your account.
              {resendMutation.isSuccess && " Check your inbox — a new link is on its way."}
              {resendMutation.isError && ` ${resendMutation.error instanceof Error ? resendMutation.error.message : "Could not send the verification email."}`}
            </p>
            <button
              onClick={() => resendMutation.mutate()}
              disabled={resendMutation.isPending || resendMutation.isSuccess}
              className="text-sm font-medium text-yellow-500 hover:text-yellow-400 disabled:opacity-60 whitespace-nowrap ml-4"
            >
              {resendMutation.isPending ? "Sending…" : resendMutation.isSuccess ? "Sent" : "Resend email"}
            </button>
          </div>
        )}

        {isLoading && <p className="text-mist-300 text-sm" role="status">Loading your career dashboard…</p>}
        {isError && <div role="alert" className="mb-6 rounded-lg border border-red-500/30 bg-red-500/10 p-4">
          <p className="text-sm text-red-300">{error instanceof Error ? error.message : "Your dashboard could not be loaded."}</p>
          <button type="button" onClick={() => refetch()} disabled={isFetching} className="mt-2 rounded border border-red-400/40 px-3 py-1.5 text-xs text-red-200 disabled:opacity-50">
            {isFetching ? "Retrying…" : "Try again"}
          </button>
        </div>}
        {!isLoading && !isError && !data && <p className="text-sm text-mist-300">No dashboard data is available yet.</p>}

        {data && (
          <>
            <div className="grid grid-cols-2 md:grid-cols-4 gap-3 mb-8">
              <StatCard label="Applications" value={data.totalApplications} />
              <StatCard label="Response rate" value={`${data.responseRatePct}%`} />
              <StatCard label="Offers" value={data.offers} />
              <StatCard label="Resume versions" value={data.resumeVersionsCreated} />
              <StatCard label="Emails sent" value={data.emailsSent} />
              <StatCard label="Referrals requested" value={data.referralsRequested} />
              <StatCard label="Referrals opened" value={data.referralsOpened} />
              <StatCard label="Interviews (7d)" value={data.lastSevenDays.interviewsScheduled} />
            </div>

            <div className="mb-8">
              <h2 className="font-display text-lg font-semibold mb-3">Application funnel</h2>
              <div className="rounded-lg border border-ink-700 bg-ink-900 p-4" style={{ height: 260 }}>
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={funnelData}>
                    <CartesianGrid strokeDasharray="3 3" stroke="#243040" />
                    <XAxis dataKey="stage" tick={{ fill: "#AEB9C6", fontSize: 11 }} />
                    <YAxis tick={{ fill: "#AEB9C6", fontSize: 11 }} allowDecimals={false} />
                    <Tooltip contentStyle={{ background: "#182230", border: "1px solid #243040" }} />
                    <Bar dataKey="count" fill="#F2B84B" radius={[4, 4, 0, 0]} />
                  </BarChart>
                </ResponsiveContainer>
              </div>
            </div>

            {data.atsTrend.length > 0 && (
              <div className="mb-8">
                <h2 className="font-display text-lg font-semibold mb-3">ATS score trend</h2>
                <div className="rounded-lg border border-ink-700 bg-ink-900 p-4" style={{ height: 220 }}>
                  <ResponsiveContainer width="100%" height="100%">
                    <LineChart data={data.atsTrend}>
                      <CartesianGrid strokeDasharray="3 3" stroke="#243040" />
                      <XAxis dataKey="date" tick={{ fill: "#AEB9C6", fontSize: 10 }} />
                      <YAxis domain={[0, 100]} tick={{ fill: "#AEB9C6", fontSize: 11 }} />
                      <Tooltip contentStyle={{ background: "#182230", border: "1px solid #243040" }} />
                      <Line type="monotone" dataKey="avgAtsScore" stroke="#F2B84B" strokeWidth={2} dot={false} />
                    </LineChart>
                  </ResponsiveContainer>
                </div>
              </div>
            )}

            {data.companyInsights.length > 0 && (
              <div>
                <h2 className="font-display text-lg font-semibold mb-3">By company</h2>
                <div className="space-y-2">
                  {data.companyInsights.map((c) => (
                    <div key={c.company} className="flex justify-between items-center rounded-lg border border-ink-700 bg-ink-900 px-4 py-2.5">
                      <span className="text-sm">{c.company}</span>
                      <span className="text-xs text-mist-300">
                        {c.applications} application{c.applications !== 1 ? "s" : ""} · latest: {STAGE_LABELS[c.latestStage] ?? c.latestStage}
                      </span>
                    </div>
                  ))}
                </div>
              </div>
            )}
          </>
        )}
      </main>
    </div>
  );
}
