import { type FormEvent, useState } from "react";
import { Link } from "react-router-dom";
import { useAuth } from "../hooks/useAuth";
import { AuthLayout } from "../components/AuthLayout";

export default function Register() {
  const { register, isRegistering, registerError } = useAuth();
  const [fullName, setFullName] = useState("");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    register({ email, password, fullName });
  }

  return (
    <AuthLayout>
      <h2 className="font-display text-2xl font-semibold text-mist-100 mb-1">Create your account</h2>
      <p className="text-mist-300 text-sm mb-8">Start your first Beast Mode run in minutes.</p>

      <form onSubmit={handleSubmit} className="space-y-4">
        <div>
          <label className="block text-sm text-mist-300 mb-1.5" htmlFor="fullName">
            Full name
          </label>
          <input
            id="fullName"
            type="text"
            required
            value={fullName}
            onChange={(e) => setFullName(e.target.value)}
            className="w-full rounded-lg border border-ink-700 bg-ink-900 px-3.5 py-2.5 text-sm text-mist-100 placeholder:text-mist-300/50 focus:outline-none focus:ring-2 focus:ring-signal-400"
            placeholder="Ada Lovelace"
          />
        </div>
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
          <label className="block text-sm text-mist-300 mb-1.5" htmlFor="password">
            Password
          </label>
          <input
            id="password"
            type="password"
            required
            minLength={10}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            className="w-full rounded-lg border border-ink-700 bg-ink-900 px-3.5 py-2.5 text-sm text-mist-100 focus:outline-none focus:ring-2 focus:ring-signal-400"
            placeholder="At least 10 characters, 1 letter + 1 number"
          />
        </div>

        {registerError && (
          <p className="text-sm text-red-500" role="alert">
            {registerError}
          </p>
        )}

        <button
          type="submit"
          disabled={isRegistering}
          className="w-full rounded-lg bg-signal-400 py-2.5 text-sm font-semibold text-ink-950 hover:bg-signal-500 transition-colors disabled:opacity-60"
        >
          {isRegistering ? "Creating account…" : "Create account"}
        </button>
      </form>

      <p className="mt-6 text-center text-sm text-mist-300">
        Already have an account?{" "}
        <Link to="/login" className="text-signal-400 hover:text-signal-500 font-medium">
          Sign in
        </Link>
      </p>
    </AuthLayout>
  );
}
