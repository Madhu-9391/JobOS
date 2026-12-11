import { type FormEvent, useEffect, useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { fetchChatHistory, fetchSkillGaps, sendChatMessage } from "../api/coach";
import { apiErrorMessage } from "../api/errors";

export default function Coach() {
  const queryClient = useQueryClient();
  const [input, setInput] = useState("");
  const bottomRef = useRef<HTMLDivElement>(null);

  const {
    data: history,
    isLoading: historyLoading,
    isError: historyError,
    error: historyErrorDetail,
    refetch: refetchHistory,
  } = useQuery({ queryKey: ["coach-history"], queryFn: fetchChatHistory });
  const {
    data: skillGaps,
    isError: skillGapsError,
    error: skillGapsErrorDetail,
    refetch: refetchSkillGaps,
  } = useQuery({ queryKey: ["skill-gaps"], queryFn: fetchSkillGaps });

  const sendMutation = useMutation({
    mutationFn: sendChatMessage,
    onSuccess: async (_response, sentMessage) => {
      // Do not erase text the user typed while an earlier request was in flight.
      setInput((current) => current === sentMessage ? "" : current);
      await queryClient.invalidateQueries({ queryKey: ["coach-history"] });
    },
  });

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: "smooth" });
  }, [history, sendMutation.isPending]);

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (!input.trim()) return;
    // Keep the draft in the input until the backend confirms the message was saved.
    sendMutation.mutate(input);
  }

  return (
    <div className="min-h-screen bg-ink-950 text-mist-100 flex flex-col">
      <main className="flex-1 flex max-w-5xl mx-auto w-full">
        <div className="flex-1 flex flex-col px-8 py-6">
          <h1 className="font-display text-xl font-semibold mb-4">Career Coach</h1>

          <div className="flex-1 overflow-y-auto space-y-4 mb-4" style={{ maxHeight: "60vh" }}>
            {historyLoading && <p className="text-sm text-mist-300">Loading your conversation…</p>}
            {historyError && <div className="rounded-lg border border-red-500/30 bg-red-500/5 p-3 text-sm" role="alert"><p>{apiErrorMessage(historyErrorDetail, "Your conversation could not be loaded.")}</p><button type="button" onClick={() => refetchHistory()} className="mt-2 text-signal-400 underline">Retry</button></div>}
            {!historyLoading && !historyError && (!history || history.length === 0) && (
              <p className="text-sm text-mist-300">
                Ask about interview prep, resume feedback, salary negotiation, or anything else
                about your search. I can see your resume, application pipeline, and common
                missing skills across jobs you've scored.
              </p>
            )}
            {history?.map((msg) => (
              <div key={msg.id} className={msg.role === "USER" ? "text-right" : "text-left"}>
                <div
                  className={`inline-block max-w-[80%] rounded-lg px-4 py-2.5 text-sm text-left whitespace-pre-wrap ${
                    msg.role === "USER"
                      ? "bg-signal-400 text-ink-950"
                      : "bg-ink-900 border border-ink-700 text-mist-100"
                  }`}
                >
                  {msg.content}
                </div>
              </div>
            ))}
            {sendMutation.isError && <p className="text-sm text-red-400" role="alert">{apiErrorMessage(sendMutation.error, "Your message could not be sent. Your draft is still available in the input.")}</p>}
            {sendMutation.isPending && (
              <div className="text-left">
                <div className="inline-block rounded-lg px-4 py-2.5 text-sm bg-ink-900 border border-ink-700 text-mist-300">
                  Thinking… (local AI can take 10-30s)
                </div>
              </div>
            )}
            <div ref={bottomRef} />
          </div>

          <form onSubmit={handleSubmit} className="flex gap-2">
            <input
              value={input}
              onChange={(e) => setInput(e.target.value)}
              placeholder="Ask your coach anything…"
              className="flex-1 rounded-lg border border-ink-700 bg-ink-900 px-4 py-2.5 text-sm focus:outline-none focus:ring-2 focus:ring-signal-400"
            />
            <button
              type="submit"
              disabled={sendMutation.isPending || !input.trim()}
              className="rounded-lg bg-signal-400 px-5 py-2.5 text-sm font-semibold text-ink-950 hover:bg-signal-500 disabled:opacity-60"
            >
              Send
            </button>
          </form>
        </div>

        <aside className="w-72 border-l border-ink-700 px-6 py-6 hidden lg:block">
          <h2 className="text-sm font-semibold text-mist-300 mb-3">Skill gaps</h2>
          <p className="text-xs text-mist-300 mb-4">
            Deterministic count — how often each skill shows up missing across jobs you've
            scored, not an AI guess.
          </p>
          {skillGapsError && <div className="text-xs text-red-400" role="alert"><p>{apiErrorMessage(skillGapsErrorDetail, "Skill-gap analysis could not be loaded.")}</p><button type="button" onClick={() => refetchSkillGaps()} className="mt-1 underline">Retry</button></div>}
          {!skillGapsError && skillGaps && skillGaps.jobsAnalyzed > 0 ? (
            <ul className="space-y-2">
              {skillGaps.topMissingSkills.map((gap) => (
                <li key={gap.skill} className="text-xs">
                  <div className="flex justify-between mb-1">
                    <span>{gap.skill}</span>
                    <span className="text-mist-300">{gap.missingFromPct}%</span>
                  </div>
                  <div className="h-1.5 rounded-full bg-ink-800 overflow-hidden">
                    <div className="h-full bg-signal-400" style={{ width: `${gap.missingFromPct}%` }} />
                  </div>
                </li>
              ))}
            </ul>
          ) : !skillGapsError ? (
            <p className="text-xs text-mist-300">No scored jobs yet.</p>
          ) : null}
        </aside>
      </main>
    </div>
  );
}
