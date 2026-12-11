import { type FormEvent, useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { useAuth } from "../hooks/useAuth";
import { AuthLayout } from "../components/AuthLayout";
import { googleLoginUrl, githubLoginUrl } from "../api/auth";

export default function Login() {
  const { login, isLoggingIn, loginError } = useAuth();
  const [searchParams] = useSearchParams();
  const oauthError = searchParams.get("oauthError");
  const oauthErrorMessage = oauthError === "account_exists"
    ? "An account already uses this email. Sign in with your existing method first."
    : oauthError === "verified_email_required"
      ? "The provider did not return a verified email address. Verify your email with the provider and try again."
      : oauthError === "unsupported_provider"
        ? "This sign-in provider is not supported."
        : null;
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    login({ email, password });
  }

  return (
    <AuthLayout>
      <h2 className="font-display text-2xl font-semibold text-mist-100 mb-1">Welcome back</h2>
      <p className="text-mist-300 text-sm mb-8">Sign in to pick up where you left off.</p>

      {oauthErrorMessage && (
        <p className="mb-5 rounded-lg border border-red-500/40 bg-red-500/10 px-3 py-2 text-sm text-red-300" role="alert">
          {oauthErrorMessage}
        </p>
      )}

      <div className="space-y-2 mb-6">
        <button
          type="button"
          onClick={() => (window.location.href = googleLoginUrl())}
          className="w-full flex items-center justify-center gap-2 rounded-lg border border-ink-700 bg-ink-900 py-2.5 text-sm font-medium text-mist-100 hover:bg-ink-800 transition-colors"
        >
          Continue with Google
        </button>
        <button
          type="button"
          onClick={() => (window.location.href = githubLoginUrl())}
          className="w-full flex items-center justify-center gap-2 rounded-lg border border-ink-700 bg-ink-900 py-2.5 text-sm font-medium text-mist-100 hover:bg-ink-800 transition-colors"
        >
          Continue with GitHub
        </button>
      </div>

      <div className="flex items-center gap-3 mb-6">
        <div className="h-px flex-1 bg-ink-700" />
        <span className="text-xs text-mist-300 uppercase tracking-wide">or</span>
        <div className="h-px flex-1 bg-ink-700" />
      </div>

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
            className="w-full rounded-lg border border-ink-700 bg-ink-900 px-3.5 py-2.5 text-sm text-mist-100 placeholder:text-mist-300/50 focus:outline-none focus:ring-2 focus:ring-signal-400"
            placeholder="you@example.com"
          />
        </div>
        <div>
          <div className="flex items-center justify-between mb-1.5">
            <label className="block text-sm text-mist-300" htmlFor="password">
              Password
            </label>
            <Link to="/forgot-password" className="text-xs text-signal-400 hover:text-signal-500">
              Forgot password?
            </Link>
          </div>
          <input
            id="password"
            type="password"
            required
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            className="w-full rounded-lg border border-ink-700 bg-ink-900 px-3.5 py-2.5 text-sm text-mist-100 focus:outline-none focus:ring-2 focus:ring-signal-400"
            placeholder="••••••••"
          />
        </div>

        {loginError && (
          <p className="text-sm text-red-500" role="alert">
            {loginError}
          </p>
        )}

        <button
          type="submit"
          disabled={isLoggingIn}
          className="w-full rounded-lg bg-signal-400 py-2.5 text-sm font-semibold text-ink-950 hover:bg-signal-500 transition-colors disabled:opacity-60"
        >
          {isLoggingIn ? "Signing in…" : "Sign in"}
        </button>
      </form>

      <p className="mt-6 text-center text-sm text-mist-300">
        New to JobOS?{" "}
        <Link to="/register" className="text-signal-400 hover:text-signal-500 font-medium">
          Create an account
        </Link>
      </p>
    </AuthLayout>
  );
}
