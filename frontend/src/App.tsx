import { lazy, Suspense, useEffect } from "react";
import { BrowserRouter, Link, Navigate, Route, Routes } from "react-router-dom";
import { attemptSilentLogin } from "./api/client";
import { useNotificationSocket } from "./hooks/useNotificationSocket";
import { ProtectedRoute } from "./components/ProtectedRoute";
import { AppShell } from "./components/AppShell";
import Login from "./pages/Login";
import ForgotPassword from "./pages/ForgotPassword";
import ResetPassword from "./pages/ResetPassword";
import VerifyEmail from "./pages/VerifyEmail";
import Register from "./pages/Register";
import OAuthCallback from "./pages/OAuthCallback";

const Settings = lazy(() => import("./pages/Settings"));
const Admin = lazy(() => import("./pages/Admin"));
const Dashboard = lazy(() => import("./pages/Dashboard"));
const Jobs = lazy(() => import("./pages/Jobs"));
const ResumeUpload = lazy(() => import("./pages/ResumeUpload"));
const TailoredResume = lazy(() => import("./pages/TailoredResume"));
const Applications = lazy(() => import("./pages/Applications"));
const Contacts = lazy(() => import("./pages/Contacts"));
const BeastMode = lazy(() => import("./pages/BeastMode"));
const Coach = lazy(() => import("./pages/Coach"));
const Copilot = lazy(() => import("./pages/Copilot"));
const ProfileResumeSync = lazy(() => import("./pages/ProfileResumeSync"));
const Discovery = lazy(() => import("./pages/Discovery"));
const CareerOS = lazy(() => import("./pages/CareerOS"));

function RouteLoading() {
  return (
    <main className="flex min-h-[50vh] items-center justify-center" aria-live="polite">
      <div className="h-8 w-8 animate-spin rounded-full border-2 border-signal-400 border-t-transparent" aria-label="Loading page" />
    </main>
  );
}

function NotFound() {
  return (
    <main className="mx-auto max-w-xl px-6 py-16 text-mist-100">
      <p className="text-xs uppercase tracking-[0.2em] text-signal-400">JobOS</p>
      <h1 className="mt-3 font-display text-3xl font-semibold">Page not found</h1>
      <p className="mt-3 text-sm text-mist-300">This link does not match any JobOS page.</p>
      <Link to="/dashboard" className="mt-6 inline-block rounded-lg bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950">
        Go to dashboard
      </Link>
    </main>
  );
}

export default function App() {
  useEffect(() => {
    attemptSilentLogin();
  }, []);

  useNotificationSocket();

  return (
    <BrowserRouter>
      <Routes>
        <Route path="/login" element={<Login />} />
        <Route path="/forgot-password" element={<ForgotPassword />} />
        <Route path="/reset-password" element={<ResetPassword />} />
        <Route path="/verify-email" element={<VerifyEmail />} />
        <Route path="/register" element={<Register />} />
        <Route path="/oauth-callback" element={<OAuthCallback />} />

        <Route element={<ProtectedRoute />}>
          <Route element={<AppShell />}>
            <Route path="/dashboard" element={<Suspense fallback={<RouteLoading />}><Dashboard /></Suspense>} />
            <Route path="/career-os" element={<Suspense fallback={<RouteLoading />}><CareerOS /></Suspense>} />
            <Route path="/jobs" element={<Suspense fallback={<RouteLoading />}><Jobs /></Suspense>} />
            <Route path="/discovery" element={<Suspense fallback={<RouteLoading />}><Discovery /></Suspense>} />
            <Route path="/settings" element={<Suspense fallback={<RouteLoading />}><Settings /></Suspense>} />
            <Route path="/admin" element={<Suspense fallback={<RouteLoading />}><Admin /></Suspense>} />
            <Route path="/resume" element={<Suspense fallback={<RouteLoading />}><ResumeUpload /></Suspense>} />
            <Route path="/tailor/:jobId" element={<Suspense fallback={<RouteLoading />}><TailoredResume /></Suspense>} />
            <Route path="/applications" element={<Suspense fallback={<RouteLoading />}><Applications /></Suspense>} />
            <Route path="/contacts" element={<Suspense fallback={<RouteLoading />}><Contacts /></Suspense>} />
            <Route path="/beast-mode" element={<Suspense fallback={<RouteLoading />}><BeastMode /></Suspense>} />
            <Route path="/coach" element={<Suspense fallback={<RouteLoading />}><Coach /></Suspense>} />
            <Route path="/copilot/:jobId" element={<Suspense fallback={<RouteLoading />}><Copilot /></Suspense>} />
            <Route path="/profile-sync" element={<Suspense fallback={<RouteLoading />}><ProfileResumeSync /></Suspense>} />
            <Route path="*" element={<NotFound />} />
          </Route>
        </Route>

        <Route path="*" element={<Navigate to="/dashboard" replace />} />
      </Routes>
    </BrowserRouter>
  );
}
