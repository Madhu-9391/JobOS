import { useState } from "react";
import type { FormEvent } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Activity, Brain, CheckCircle2, Compass, Cpu, Database, RefreshCw, ShieldCheck, Sparkles, Target, Trash2 } from "lucide-react";
import type { LucideIcon } from "lucide-react";
import { apiErrorMessage } from "../api/errors";
import {
  CareerTask, createCareerPlan, deleteCareerMemory, executeCareerTask, fetchCareerMemories, fetchCareerOverview, fetchCareerPlan,
  recordCareerOutcome, saveCareerMemory, updateCareerTask,
} from "../api/careerOs";

const priorityStyle: Record<string, string> = {
  CRITICAL: "border-rose-500/40 text-rose-300 bg-rose-500/10",
  HIGH: "border-amber-500/40 text-amber-300 bg-amber-500/10",
  MEDIUM: "border-sky-500/40 text-sky-300 bg-sky-500/10",
  LOW: "border-ink-600 text-mist-300 bg-ink-800",
};
const statusStyle: Record<string, string> = {
  READY: "text-signal-400", RUNNING: "text-sky-300", IN_PROGRESS: "text-sky-200", BLOCKED: "text-amber-300", COMPLETED: "text-emerald-300", FAILED: "text-rose-300",
};
function Metric({ label, value, icon: Icon }: { label: string; value: number; icon: LucideIcon }) {
  return <div className="rounded-xl border border-ink-700 bg-ink-900 p-4"><div className="flex items-center justify-between text-mist-300"><span className="text-xs uppercase tracking-wider">{label}</span><Icon size={16} /></div><p className="mt-2 text-2xl font-semibold">{value}</p></div>;
}
function TaskCard({ task, onAction, onOutcome, onExecute, busy }: { task: CareerTask; onAction: (id: string, action: "START" | "COMPLETE" | "BLOCK") => void; onOutcome: (id: string, outcome: string) => void; onExecute: (id: string) => void; busy: boolean }) {
  return <article className="rounded-xl border border-ink-700 bg-ink-900 p-4">
    <div className="flex flex-wrap items-start justify-between gap-3">
      <div><p className="text-[11px] uppercase tracking-[.16em] text-mist-400">{task.agentType.replace(/_/g, " ")}</p><h3 className="mt-1 font-semibold">{task.title}</h3></div>
      <div className="flex gap-2"><span className={`rounded-full border px-2 py-1 text-[10px] font-semibold ${priorityStyle[task.priority]}`}>{task.priority}</span><span className={`pt-1 text-xs ${statusStyle[task.status] ?? "text-mist-300"}`}>{task.status === "IN_PROGRESS" ? "IN PROGRESS" : task.status}</span></div>
    </div>
    <p className="mt-3 text-sm text-mist-300">{task.rationale}</p>
    <div className="mt-3 rounded-lg bg-ink-950 p-3 text-sm leading-6 text-mist-100">{task.recommendedAction}</div>
    {task.status !== "COMPLETED" && task.status !== "CANCELLED" && task.status !== "FAILED" && <div className="mt-4 flex flex-wrap items-center gap-2">
      {(task.status === "READY" || task.status === "BLOCKED") && <><button disabled={busy || task.attempts >= task.maxAttempts} onClick={() => onExecute(task.id)} className="rounded-lg border border-signal-500/40 px-3 py-2 text-xs text-signal-400 hover:bg-signal-500/10 disabled:opacity-50">Run specialist agent</button><button disabled={busy} onClick={() => onAction(task.id, "START")} className="rounded-lg border border-ink-600 px-3 py-2 text-xs hover:bg-ink-800 disabled:opacity-50">Mark in progress</button></>}
      <button disabled={busy} onClick={() => onAction(task.id, "COMPLETE")} className="rounded-lg bg-signal-500 px-3 py-2 text-xs font-semibold text-ink-950 hover:bg-signal-400 disabled:opacity-50">Mark complete</button>
      {task.status !== "RUNNING" && task.status !== "BLOCKED" && <button disabled={busy} onClick={() => onAction(task.id, "BLOCK")} className="rounded-lg border border-ink-600 px-3 py-2 text-xs text-mist-300 hover:bg-ink-800 disabled:opacity-50">Blocked</button>}
      <span className="ml-auto text-[11px] text-mist-400">Attempts {task.attempts}/{task.maxAttempts}</span>
    </div>}
    {task.result && <div className="mt-4 rounded-lg border border-signal-500/20 bg-ink-950 p-3"><p className="mb-2 text-[10px] uppercase tracking-wider text-signal-400">Specialist agent output · review before acting</p><pre className="whitespace-pre-wrap font-sans text-xs leading-5 text-mist-200">{task.result}</pre></div>}
    {task.status === "COMPLETED" && <div className="mt-3 flex items-center justify-between"><span className="flex items-center gap-2 text-xs text-emerald-300"><CheckCircle2 size={14}/> Marked complete</span><div className="flex gap-2"><button onClick={() => onOutcome(task.id, "POSITIVE")} className="text-xs text-mist-300 hover:text-emerald-300">Useful outcome</button><button onClick={() => onOutcome(task.id, "NEGATIVE")} className="text-xs text-mist-300 hover:text-rose-300">No improvement</button></div></div>}
  </article>;
}

export default function CareerOS() {
  const qc = useQueryClient();
  const [goal, setGoal] = useState("Improve my job-search outcomes and get interview-ready for the best-fit roles");
  const [memoryKey, setMemoryKey] = useState(""); const [category, setCategory] = useState("CAREER_GOAL"); const [content, setContent] = useState("");
  const [activeRun, setActiveRun] = useState<{run: {id:string;goal:string;status:string};tasks:CareerTask[]}|null>(null);
  const [feedback, setFeedback] = useState<{ kind: "success" | "error"; message: string } | null>(null);
  const overview = useQuery({ queryKey: ["career-os-overview"], queryFn: fetchCareerOverview });
  const memories = useQuery({ queryKey: ["career-os-memory"], queryFn: fetchCareerMemories });
  const refreshActivePlan = async (): Promise<boolean> => {
    if (!activeRun) return true;
    try {
      setActiveRun(await fetchCareerPlan(activeRun.run.id));
      return true;
    } catch {
      setFeedback({ kind: "error", message: "The action was saved, but the latest plan could not be refreshed. Use Refresh to reload it." });
      return false;
    }
  };
  const planMutation = useMutation({
    mutationFn: () => createCareerPlan(goal),
    onSuccess: async (data) => { setActiveRun(data); setFeedback({ kind: "success", message: "Career plan created." }); await qc.invalidateQueries({ queryKey: ["career-os-overview"] }); },
    onError: (error) => setFeedback({ kind: "error", message: apiErrorMessage(error, "Could not generate a career plan.") }),
  });
  const executeMutation = useMutation({
    mutationFn: executeCareerTask,
    onSuccess: async () => { const refreshed = await refreshActivePlan(); await qc.invalidateQueries({queryKey:["career-os-overview"]}); if (refreshed) setFeedback({ kind: "success", message: "Specialist task execution was requested." }); },
    onError: (error) => setFeedback({ kind: "error", message: apiErrorMessage(error, "The specialist task could not be executed.") }),
  });
  const actionMutation = useMutation({
    mutationFn: ({id,action}:{id:string;action:"START"|"COMPLETE"|"BLOCK"}) => updateCareerTask(id,action),
    onSuccess: async () => { const refreshed = await refreshActivePlan(); await qc.invalidateQueries({ queryKey: ["career-os-overview"] }); if (refreshed) setFeedback({ kind: "success", message: "Task status updated." }); },
    onError: (error) => setFeedback({ kind: "error", message: apiErrorMessage(error, "The task status could not be updated.") }),
  });
  const memoryMutation = useMutation({
    mutationFn: saveCareerMemory,
    onSuccess: async () => { setMemoryKey("");setContent("");await Promise.all([qc.invalidateQueries({queryKey:["career-os-memory"]}),qc.invalidateQueries({queryKey:["career-os-overview"]})]);setFeedback({ kind: "success", message: "Career memory saved." }); },
    onError: (error) => setFeedback({ kind: "error", message: apiErrorMessage(error, "Career memory could not be saved.") }),
  });
  const deleteMutation = useMutation({
    mutationFn: deleteCareerMemory,
    onSuccess: async () => { await Promise.all([qc.invalidateQueries({queryKey:["career-os-memory"]}),qc.invalidateQueries({queryKey:["career-os-overview"]})]);setFeedback({ kind: "success", message: "Career memory deleted." }); },
    onError: (error) => setFeedback({ kind: "error", message: apiErrorMessage(error, "Career memory could not be deleted.") }),
  });
  const outcomeMutation = useMutation({
    mutationFn: ({id,outcome}:{id:string;outcome:string}) => recordCareerOutcome(id,outcome),
    onSuccess: async () => { await qc.invalidateQueries({queryKey:["career-os-overview"]});setFeedback({ kind: "success", message: "Outcome feedback saved." }); },
    onError: (error) => setFeedback({ kind: "error", message: apiErrorMessage(error, "Outcome feedback could not be saved.") }),
  });
  const currentTasks = activeRun?.tasks ?? [];
  function submitMemory(e: FormEvent) { e.preventDefault(); memoryMutation.mutate({key:memoryKey,category,content}); }
  return <div className="min-h-screen bg-ink-950 text-mist-100">
    <main className="mx-auto max-w-7xl px-5 py-8">
      <div className="mb-8 flex flex-col justify-between gap-4 md:flex-row md:items-end"><div><div className="mb-2 flex items-center gap-2 text-xs uppercase tracking-[.2em] text-signal-400"><Sparkles size={14}/> Flagship agentic layer</div><h1 className="text-3xl font-semibold">Career Command Center</h1><p className="mt-2 max-w-2xl text-sm leading-6 text-mist-300">One control plane for your job search. It turns your actual pipeline data into prioritized work, remembers career context you choose to save, and learns from outcomes you record.</p></div><button onClick={() => {overview.refetch();memories.refetch();}} className="flex items-center gap-2 self-start rounded-lg border border-ink-600 px-3 py-2 text-xs hover:bg-ink-800"><RefreshCw size={14}/> Refresh</button></div>
      {feedback && <div className={`mb-5 rounded-lg border p-3 text-sm ${feedback.kind === "error" ? "border-rose-500/30 bg-rose-500/5 text-rose-300" : "border-emerald-500/30 bg-emerald-500/5 text-emerald-300"}`} role={feedback.kind === "error" ? "alert" : "status"}>{feedback.message}</div>}
      {overview.isLoading && <p className="mb-4 text-sm text-mist-300">Loading career intelligence…</p>}
      {overview.isError && <div className="mb-4 rounded-lg border border-rose-500/30 bg-rose-500/5 p-3 text-sm text-rose-300" role="alert"><p>{apiErrorMessage(overview.error, "Career intelligence could not be loaded.")}</p><button type="button" onClick={() => overview.refetch()} className="mt-2 underline">Retry</button></div>}
      {memories.isError && <div className="mb-4 rounded-lg border border-rose-500/30 bg-rose-500/5 p-3 text-sm text-rose-300" role="alert"><p>{apiErrorMessage(memories.error, "Career memories could not be loaded.")}</p><button type="button" onClick={() => memories.refetch()} className="mt-2 underline">Retry</button></div>}
      <section className="mb-8 grid grid-cols-2 gap-3 lg:grid-cols-5">{overview.data && <><Metric label="Job matches" value={overview.data.metrics.jobMatches} icon={Compass}/><Metric label="Applications" value={overview.data.metrics.applications} icon={Target}/><Metric label="Open agent tasks" value={overview.data.metrics.activeTasks} icon={Cpu}/><Metric label="Career memories" value={overview.data.metrics.memories} icon={Brain}/><Metric label="Plans created" value={overview.data.metrics.plansCreated} icon={Activity}/></>}</section>
      <section className="mb-8 grid gap-6 lg:grid-cols-[1.1fr_.9fr]">
        <div className="rounded-xl border border-ink-700 bg-ink-900 p-5"><div className="flex items-center gap-2"><Compass size={18} className="text-signal-400"/><h2 className="font-semibold">Orchestrator</h2></div><p className="mt-2 text-sm text-mist-300">The planner checks your current matches, applications, resume state and recorded outcomes. It creates a prioritized plan; it does not silently submit applications or send messages.</p><label className="mt-4 block text-xs text-mist-300">What outcome should the system optimize for?</label><textarea value={goal} onChange={e=>setGoal(e.target.value)} rows={2} className="mt-2 w-full rounded-lg border border-ink-600 bg-ink-950 p-3 text-sm outline-none focus:border-signal-500"/><button disabled={planMutation.isPending || !goal.trim()} onClick={()=>planMutation.mutate()} className="mt-3 flex items-center gap-2 rounded-lg bg-signal-500 px-4 py-2.5 text-sm font-semibold text-ink-950 hover:bg-signal-400 disabled:opacity-50"><Sparkles size={15}/>{planMutation.isPending?"Planning…":"Generate career plan"}</button>{planMutation.isError && <p className="mt-2 text-xs text-rose-300" role="alert">{apiErrorMessage(planMutation.error, "Could not generate a career plan. Check the database and AI provider connection.")}</p>}</div>
        <div className="rounded-xl border border-ink-700 bg-ink-900 p-5"><div className="flex items-center gap-2"><ShieldCheck size={18} className="text-emerald-300"/><h2 className="font-semibold">Agent operating rules</h2></div><ul className="mt-3 space-y-2 text-sm text-mist-300"><li>• Every task is tied to your authenticated user account.</li><li>• Plans use real JobOS records, not invented job-market data.</li><li>• Failed running tasks are recovered after a 10-minute lease; retries are capped at three.</li><li>• Application submission, external email and legal declarations remain approval-gated.</li><li>• Feedback is stored as outcomes; recommendations can be reviewed against it.</li></ul></div>
      </section>
      {activeRun && <section className="mb-8"><div className="mb-3 flex flex-wrap items-center justify-between gap-2"><div><h2 className="text-xl font-semibold">Your active plan</h2><p className="mt-1 text-xs text-mist-400">{activeRun.run.goal}</p></div><span className="rounded-full border border-signal-500/30 px-3 py-1 text-xs text-signal-400">{activeRun.run.status}</span></div><div className="grid gap-3 lg:grid-cols-2">{currentTasks.map(task=><TaskCard key={task.id} task={task} busy={actionMutation.isPending || executeMutation.isPending} onExecute={(id)=>executeMutation.mutate(id)} onAction={(id,action)=>actionMutation.mutate({id,action})} onOutcome={(id,outcome)=>outcomeMutation.mutate({id,outcome})}/>)}</div></section>}
      <section className="mb-8 grid gap-6 lg:grid-cols-[.9fr_1.1fr]">
        <div className="rounded-xl border border-ink-700 bg-ink-900 p-5"><div className="flex items-center gap-2"><Database size={18} className="text-signal-400"/><h2 className="font-semibold">Persistent career memory</h2></div><p className="mt-2 text-xs leading-5 text-mist-300">Save facts that should shape future plans: target roles, location preferences, salary floor, constraints and career goals. You control and can delete these records.</p><form onSubmit={submitMemory} className="mt-4 space-y-2"><input required value={memoryKey} onChange={e=>setMemoryKey(e.target.value)} placeholder="Memory key (e.g. target-role)" className="w-full rounded-lg border border-ink-600 bg-ink-950 p-2.5 text-sm"/><select value={category} onChange={e=>setCategory(e.target.value)} className="w-full rounded-lg border border-ink-600 bg-ink-950 p-2.5 text-sm"><option>CAREER_GOAL</option><option>TARGET_ROLE</option><option>LOCATION</option><option>CONSTRAINT</option><option>SKILL</option><option>PREFERENCE</option><option>OTHER</option></select><textarea required value={content} onChange={e=>setContent(e.target.value)} rows={3} placeholder="The exact fact you want JobOS to retain…" className="w-full rounded-lg border border-ink-600 bg-ink-950 p-2.5 text-sm"/><button disabled={memoryMutation.isPending} className="rounded-lg border border-signal-500/40 px-3 py-2 text-xs text-signal-400 hover:bg-signal-500/10">Save memory</button></form></div>
        <div className="rounded-xl border border-ink-700 bg-ink-900 p-5"><div className="flex items-center gap-2"><Brain size={18} className="text-signal-400"/><h2 className="font-semibold">Remembered context</h2></div><div className="mt-4 space-y-2">{memories.isLoading ? <p className="text-sm text-mist-400">Loading saved memories…</p> : memories.isError ? null : memories.data?.length ? memories.data.map(m=><div key={m.id} className="flex items-start justify-between gap-3 rounded-lg bg-ink-950 p-3"><div><p className="text-[10px] uppercase tracking-wider text-signal-400">{m.category} · {m.key}</p><p className="mt-1 whitespace-pre-wrap text-sm text-mist-200">{m.content}</p></div><button title="Delete memory" onClick={()=>{if(window.confirm(`Delete the saved memory “${m.key}”?`)) deleteMutation.mutate(m.id);}} className="text-mist-400 hover:text-rose-300"><Trash2 size={15}/></button></div>):<p className="text-sm text-mist-400">No saved career memories yet.</p>}</div></div>
      </section>
      <section className="mb-8 grid gap-6 lg:grid-cols-[1fr_1fr]"><div className="rounded-xl border border-ink-700 bg-ink-900 p-5"><h2 className="flex items-center gap-2 font-semibold"><Cpu size={17} className="text-signal-400"/> Specialist agents</h2><div className="mt-4 grid gap-3 sm:grid-cols-2">{overview.data?.agents.map(agent=><div key={agent.id} className="rounded-lg border border-ink-700 bg-ink-950 p-3"><p className="text-sm font-medium">{agent.name}</p><p className="mt-1 text-xs leading-5 text-mist-400">{agent.purpose}</p></div>)}</div></div><div className="rounded-xl border border-ink-700 bg-ink-900 p-5"><h2 className="flex items-center gap-2 font-semibold"><Activity size={17} className="text-signal-400"/> Outcome learning log</h2><p className="mt-2 text-xs text-mist-400">Feedback is aggregated by agent and outcome. This is transparent evidence tracking, not a claim that a trained model has learned your preferences.</p><div className="mt-4 space-y-2">{overview.data?.outcomes.length ? overview.data.outcomes.map((o,i)=><div key={`${o.agentType}-${o.outcome}-${i}`} className="flex justify-between rounded-lg bg-ink-950 px-3 py-2 text-xs"><span>{o.agentType.replace(/_/g, " ")} · {o.outcome}</span><strong>{o.total}</strong></div>):<p className="text-sm text-mist-400">No outcomes recorded yet. Complete a task and record whether it helped.</p>}</div></div></section>
      <section><h2 className="mb-3 text-lg font-semibold">Recent orchestration runs</h2><div className="overflow-hidden rounded-xl border border-ink-700">{overview.data?.recentRuns.length ? overview.data.recentRuns.map(run=><button key={run.id} onClick={async()=>{try{setActiveRun(await fetchCareerPlan(run.id));setFeedback(null);}catch(error){setFeedback({kind:"error",message:apiErrorMessage(error,"The selected career plan could not be loaded.")});}}} className="flex w-full flex-wrap items-center justify-between gap-2 border-b border-ink-700 bg-ink-900 px-4 py-3 text-left last:border-0 hover:bg-ink-800"><span><span className="block text-sm">{run.goal}</span><span className="mt-1 block text-[11px] text-mist-400">{new Date(run.createdAt).toLocaleString()}</span></span><span className="text-xs text-signal-400">{run.status}</span></button>):<p className="bg-ink-900 p-4 text-sm text-mist-400">No plans generated yet.</p>}</div></section>
    </main>
  </div>;
}
