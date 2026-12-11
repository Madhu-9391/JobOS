import { type FormEvent, useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router-dom";
import { useMutation } from "@tanstack/react-query";
import { AuthLayout } from "../components/AuthLayout";
import { resetPasswordRequest } from "../api/auth";
import { apiErrorMessage } from "../api/errors";

export default function ResetPassword() {
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const token = searchParams.get("token") ?? "";
  const [newPassword, setNewPassword] = useState("");
  const [confirmPassword, setConfirmPassword] = useState("");
  const [mismatchError, setMismatchError] = useState(false);

  const mutation = useMutation({
    mutationFn: () => resetPasswordRequest(token, newPassword),
    onSuccess: () => navigate("/login"),
  });

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (newPassword !== confirmPassword) {
      setMismatchError(true);
      return;
    }
    setMismatchError(false);
    mutation.mutate();
  }

  function extractErrorMessage(error: unknown): string {
    return apiErrorMessage(error, "This reset link is invalid or has expired. Check the link and request a new one if needed.");
  }

  if (!token) {
    return (
      <AuthLayout>
        <p className="text-sm text-red-500">
          No reset token found in the URL. Please use the link from your email, or{" "}
          <Link to="/forgot-password" className="text-signal-400 hover:text-signal-500">
            request a new one
          </Link>
          .
        </p>
      </AuthLayout>
    );
  }

  return (
    <AuthLayout>
      <h2 className="font-display text-2xl font-semibold text-mist-100 mb-1">Choose a new password</h2>
      <p className="text-mist-300 text-sm mb-8">This will sign you out of all other devices.</p>

      <form onSubmit={handleSubmit} className="space-y-4">
        <div>
          <label className="block text-sm text-mist-300 mb-1.5" htmlFor="new-password">
            New password
          </label>
          <input
            id="new-password"
            type="password"
            required
            minLength={8}
            value={newPassword}
            onChange={(e) => setNewPassword(e.target.value)}
            className="w-full rounded-lg border border-ink-700 bg-ink-900 px-3.5 py-2.5 text-sm text-mist-100 focus:outline-none focus:ring-2 focus:ring-signal-400"
            placeholder="••••••••"
          />
        </div>
        <div>
          <label className="block text-sm text-mist-300 mb-1.5" htmlFor="confirm-password">
            Confirm password
          </label>
          <input
            id="confirm-password"
            type="password"
            required
            minLength={8}
            value={confirmPassword}
            onChange={(e) => setConfirmPassword(e.target.value)}
            className="w-full rounded-lg border border-ink-700 bg-ink-900 px-3.5 py-2.5 text-sm text-mist-100 focus:outline-none focus:ring-2 focus:ring-signal-400"
            placeholder="••••••••"
          />
        </div>

        {mismatchError && (
          <p className="text-sm text-red-500" role="alert">Passwords don't match.</p>
        )}
        {mutation.isError && (
          <p className="text-sm text-red-500" role="alert">{extractErrorMessage(mutation.error)}</p>
        )}

        <button
          type="submit"
          disabled={mutation.isPending}
          className="w-full rounded-lg bg-signal-400 py-2.5 text-sm font-semibold text-ink-950 hover:bg-signal-500 transition-colors disabled:opacity-60"
        >
          {mutation.isPending ? "Resetting…" : "Reset password"}
        </button>
      </form>
    </AuthLayout>
  );
}
