import { useEffect } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { useMutation } from "@tanstack/react-query";
import { AuthLayout } from "../components/AuthLayout";
import { verifyEmailRequest } from "../api/auth";
import { apiErrorMessage } from "../api/errors";

export default function VerifyEmail() {
  const [searchParams] = useSearchParams();
  const token = searchParams.get("token") ?? "";

  const mutation = useMutation({ mutationFn: () => verifyEmailRequest(token) });

  useEffect(() => {
    if (token) mutation.mutate();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [token]);

  function extractErrorMessage(error: unknown): string {
    return apiErrorMessage(error, "This verification link is invalid or has expired. Request a new verification email.");
  }

  return (
    <AuthLayout>
      <h2 className="font-display text-2xl font-semibold text-mist-100 mb-4">Email verification</h2>

      {!token && (
        <p className="text-sm text-red-500">No verification token found in the URL.</p>
      )}
      {mutation.isPending && <p className="text-sm text-mist-300">Verifying…</p>}
      {mutation.isSuccess && (
        <p className="text-sm text-mist-100 bg-ink-900 border border-ink-700 rounded-lg px-4 py-3">
          Your email is verified. You're all set.
        </p>
      )}
      {mutation.isError && (
        <p className="text-sm text-red-500" role="alert">{extractErrorMessage(mutation.error)}</p>
      )}

      <p className="mt-6 text-center text-sm text-mist-300">
        <Link to="/jobs" className="text-signal-400 hover:text-signal-500 font-medium">
          Go to JobOS →
        </Link>
      </p>
    </AuthLayout>
  );
}
