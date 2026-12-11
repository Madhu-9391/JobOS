import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useAuthStore } from "../store/authStore";
import {
  fetchSystemStats, fetchAdminUsers, updateUserRole, disableUser, enableUser,
} from "../api/admin";

function StatCard({ label, value }: { label: string; value: number }) {
  return (
    <div className="rounded-lg border border-ink-700 bg-ink-900 p-4">
      <p className="text-xs uppercase tracking-wide text-mist-300 mb-1">{label}</p>
      <p className="font-display text-2xl font-semibold">{value.toLocaleString()}</p>
    </div>
  );
}

export default function Admin() {
  const currentUser = useAuthStore((s) => s.user);
  const queryClient = useQueryClient();
  const [page, setPage] = useState(0);
  const [includeDisabled, setIncludeDisabled] = useState(false);

  const { data: stats } = useQuery({ queryKey: ["admin-stats"], queryFn: fetchSystemStats });
  const { data: usersPage } = useQuery({
    queryKey: ["admin-users", page, includeDisabled],
    queryFn: () => fetchAdminUsers(page, 25, includeDisabled),
  });

  const invalidate = () => {
    queryClient.invalidateQueries({ queryKey: ["admin-users"] });
    queryClient.invalidateQueries({ queryKey: ["admin-stats"] });
  };

  const roleMutation = useMutation({
    mutationFn: ({ userId, role }: { userId: string; role: "USER" | "ADMIN" }) => updateUserRole(userId, role),
    onSuccess: invalidate,
  });
  const disableMutation = useMutation({ mutationFn: disableUser, onSuccess: invalidate });
  const enableMutation = useMutation({ mutationFn: enableUser, onSuccess: invalidate });

  // This is a UX convenience, not the real access control - the actual enforcement is
  // server-side (SecurityConfig requires ROLE_ADMIN on every /api/admin/** call regardless
  // of what this page renders). Hiding the page for non-admins here just avoids showing a
  // page full of 403 errors to someone who was never going to get real data back anyway.
  if (currentUser?.role !== "ADMIN") {
    return (
      <div className="min-h-screen bg-ink-950 text-mist-100 flex items-center justify-center">
        <p className="text-sm text-mist-300">You don't have access to this page.</p>
      </div>
    );
  }

  return (
    <div className="min-h-screen bg-ink-950 text-mist-100">
      <main className="px-8 py-10 max-w-5xl mx-auto">
        <h1 className="font-display text-2xl font-semibold mb-8">System overview</h1>

        {stats && (
          <div className="grid grid-cols-2 md:grid-cols-5 gap-3 mb-10">
            <StatCard label="Total users" value={stats.totalUsers} />
            <StatCard label="Active users" value={stats.activeUsers} />
            <StatCard label="Disabled" value={stats.disabledUsers} />
            <StatCard label="Beast Mode on" value={stats.beastModeEnabledUsers} />
            <StatCard label="Beast Mode runs" value={stats.totalBeastModeRuns} />
            <StatCard label="Jobs ingested" value={stats.totalJobsIngested} />
            <StatCard label="Applications" value={stats.totalApplications} />
            <StatCard label="Resumes tailored" value={stats.totalResumesTailored} />
            <StatCard label="Referrals sent" value={stats.totalReferralsSent} />
            <StatCard label="Cover letters" value={stats.totalCoverLettersGenerated} />
          </div>
        )}

        <div className="flex items-center justify-between mb-4">
          <h2 className="font-display text-lg font-semibold">Users</h2>
          <label className="flex items-center gap-2 text-xs text-mist-300">
            <input
              type="checkbox"
              checked={includeDisabled}
              onChange={(e) => { setIncludeDisabled(e.target.checked); setPage(0); }}
            />
            Show disabled accounts
          </label>
        </div>

        <div className="space-y-2 mb-4">
          {usersPage?.content.map((u) => (
            <div key={u.id} className={`flex items-center justify-between rounded-lg border px-4 py-3 ${
              u.disabled ? "border-red-500/30 bg-red-500/5 opacity-70" : "border-ink-700 bg-ink-900"
            }`}>
              <div>
                <p className="text-sm font-medium">
                  {u.fullName} <span className="text-mist-300 font-normal">· {u.email}</span>
                  {u.disabled && <span className="ml-2 text-xs text-red-500">disabled</span>}
                </p>
                <p className="text-xs text-mist-300 mt-0.5">
                  {u.oauthAccount ? "OAuth account" : "Email/password"} ·{" "}
                  {u.emailVerified ? "verified" : "unverified"} ·{" "}
                  {u.beastModeEnabled ? "Beast Mode on" : "Beast Mode off"} ·{" "}
                  joined {new Date(u.createdAt).toLocaleDateString()}
                </p>
              </div>
              <div className="flex items-center gap-3">
                <select
                  value={u.role}
                  onChange={(e) => roleMutation.mutate({ userId: u.id, role: e.target.value as "USER" | "ADMIN" })}
                  disabled={u.id === currentUser.id && u.role === "ADMIN"}
                  className="rounded border border-ink-700 bg-ink-800 px-2 py-1 text-xs disabled:opacity-50"
                  title={u.id === currentUser.id ? "You can't remove your own admin role" : ""}
                >
                  <option value="USER">USER</option>
                  <option value="ADMIN">ADMIN</option>
                </select>
                {u.disabled ? (
                  <button
                    onClick={() => enableMutation.mutate(u.id)}
                    className="text-xs text-signal-400 hover:text-signal-500"
                  >
                    Re-enable
                  </button>
                ) : (
                  <button
                    onClick={() => disableMutation.mutate(u.id)}
                    disabled={u.id === currentUser.id}
                    className="text-xs text-red-500 hover:text-red-400 disabled:opacity-40"
                  >
                    Disable
                  </button>
                )}
              </div>
            </div>
          ))}
        </div>

        {usersPage && usersPage.totalPages > 1 && (
          <div className="flex items-center gap-3">
            <button
              onClick={() => setPage((p) => Math.max(0, p - 1))}
              disabled={page === 0}
              className="text-xs text-mist-300 hover:text-mist-100 disabled:opacity-40"
            >
              ← Prev
            </button>
            <span className="text-xs text-mist-300">
              Page {usersPage.number + 1} of {usersPage.totalPages}
            </span>
            <button
              onClick={() => setPage((p) => p + 1)}
              disabled={page >= usersPage.totalPages - 1}
              className="text-xs text-mist-300 hover:text-mist-100 disabled:opacity-40"
            >
              Next →
            </button>
          </div>
        )}
      </main>
    </div>
  );
}
