import { type FormEvent, useState } from "react";
import { Link } from "react-router-dom";
import { useMutation } from "@tanstack/react-query";
import { AuthLayout } from "../components/AuthLayout";
import { forgotPasswordRequest } from "../api/auth";

export default function ForgotPassword() {
  const [email, setEmail] = useState("");
  const mutation = useMutation({ mutationFn: forgotPasswordRequest });

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    mutation.mutate(email);
  }

  return (
    <AuthLayout>
      <h2 className="font-display text-2xl font-semibold text-mist-100 mb-1">Reset your password</h2>
      <p className="text-mist-300 text-sm mb-8">
        Enter your email and we'll send a reset link if an account exists.
      </p>

      {mutation.isSuccess ? (
        <p className="text-sm text-mist-100 bg-ink-900 border border-ink-700 rounded-lg px-4 py-3">
          If an account exists for that email, a reset link is on its way. It expires in 60
          minutes and can only be used once.
        </p>
      ) : (
        <form onSubmit={handleSubmit} className="space-y-4">
          <div>
            <label className="block text-sm text-mist-300 mb-1.5" htmlFor="email">
              Email
            </label>
            <input
              id="email"
              type="email"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              className="w-full rounded-lg border border-ink-700 bg-ink-900 px-3.5 py-2.5 text-sm text-mist-100 focus:outline-none focus:ring-2 focus:ring-signal-400"
              placeholder="you@example.com"
            />
          </div>

          <button
            type="submit"
            disabled={mutation.isPending}
            className="w-full rounded-lg bg-signal-400 py-2.5 text-sm font-semibold text-ink-950 hover:bg-signal-500 transition-colors disabled:opacity-60"
          >
            {mutation.isPending ? "Sending…" : "Send reset link"}
          </button>
        </form>
      )}

      <p className="mt-6 text-center text-sm text-mist-300">
        <Link to="/login" className="text-signal-400 hover:text-signal-500 font-medium">
          Back to sign in
        </Link>
      </p>
    </AuthLayout>
  );
}
