import type { ReactNode } from "react";

/**
 * Signature element: a vertical stepped pipeline (Applied → Interview → Offer) rendered as
 * ambient background art. It's the one visual flourish on this screen — everything else
 * stays quiet — and it's literal: JobOS's whole pitch is turning a messy job search into
 * a run pipeline, so the login screen for a "pipeline" product should feel like one.
 */
function PipelineArt() {
  const stages = ["Discover", "Tailor", "Apply", "Refer", "Interview", "Offer"];
  return (
    <div className="hidden lg:flex lg:w-[42%] flex-col justify-center bg-ink-900 border-r border-ink-700 px-14 relative overflow-hidden">
      <div className="absolute inset-0 bg-grid opacity-40" />
      <div className="relative z-10">
        <div className="mb-10">
          <div className="font-mono text-xs tracking-[0.2em] text-signal-400 uppercase mb-2">
            JobOS
          </div>
          <h1 className="font-display text-3xl font-semibold text-mist-100 leading-tight">
            One pipeline.
            <br />
            Every application.
          </h1>
        </div>
        <ol className="space-y-0">
          {stages.map((stage, i) => (
            <li key={stage} className="flex items-start gap-4">
              <div className="flex flex-col items-center">
                <div
                  className={`h-2.5 w-2.5 rounded-full ${
                    i === 0 ? "bg-signal-400" : "bg-ink-600"
                  }`}
                />
                {i < stages.length - 1 && <div className="h-10 w-px bg-ink-700" />}
              </div>
              <span
                className={`font-mono text-sm pt-[-2px] ${
                  i === 0 ? "text-mist-100" : "text-mist-300/70"
                }`}
              >
                {stage}
              </span>
            </li>
          ))}
        </ol>
      </div>
    </div>
  );
}

export function AuthLayout({ children }: { children: ReactNode }) {
  return (
    <div className="min-h-screen flex bg-ink-950">
      <PipelineArt />
      <div className="flex-1 flex items-center justify-center px-6">
        <div className="w-full max-w-sm">{children}</div>
      </div>
    </div>
  );
}
