import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  createProvider,
  deleteProvider,
  fetchCloudSettings,
  fetchProviders,
  fetchRouting,
  fetchModelOptions,
  fetchAiExecutionStatus,
  fetchLocalModels,
  LOCAL_AI_PROVIDER,
  type AiTaskStatus,
  PROVIDER_TYPES,
  providerLabel,
  setCloudEnabled,
  setPin,
  testProvider,
  updateProvider,
  type AiProvider,
  type AiTask,
  type ProviderType,
  type TestResult,
  type TaskRouting,
} from "../api/aiProviders";
import { apiErrorMessage } from "../api/errors";

const TASK_LABELS: Record<AiTask, string> = {
  RESUME_TAILORING: "Resume tailoring",
  RESUME_EXTRACTION: "Reading your resume",
  COVER_LETTER: "Cover letters",
  INTERVIEW_PREP: "Interview prep",
  CAREER_COACH: "Career coach",
  CAREER_ORCHESTRATION: "Career OS planning and orchestration",
  ATS_KEYWORD_EXTRACTION: "Job keyword analysis",
  ATS_CONTEXTUAL_SCORING: "Contextual ATS scoring",
  APPLICATION_FORM_ANSWER: "Application form answers",
  FOLLOWUP_DRAFT: "Follow-up drafts",
  REFERRAL_DRAFT: "Referral drafts",
};

const MIN_KEY_LENGTH = 8;

const inputClass = "rounded border border-ink-700 bg-ink-900 px-3 py-2 text-sm";
const linkButton = "text-xs text-signal-400 hover:text-signal-500 disabled:opacity-60";

function describeLastTest(provider: AiProvider): string {
  if (!provider.lastTestStatus) return "Not tested yet";
  const when = provider.lastTestedAt ? ` on ${new Date(provider.lastTestedAt).toLocaleString()}` : "";
  return provider.lastTestStatus === "OK" ? `Last test passed${when}` : `Last test failed${when}`;
}

/**
 * A user's own AI provider keys. API keys are deliberately handled in plain async handlers and
 * local state - never in react-query mutations, whose variables the library keeps in memory for
 * minutes - and the key field is cleared as soon as a key has been saved.
 */
export function AiProvidersSection() {
  const queryClient = useQueryClient();
  const { data: providers = [] } = useQuery({ queryKey: ["ai-providers"], queryFn: fetchProviders });
  const { data: settings } = useQuery({ queryKey: ["ai-settings"], queryFn: fetchCloudSettings });
  const { data: routing = [], isError: routingError, refetch: refetchRouting } = useQuery({ queryKey: ["ai-routing"], queryFn: fetchRouting });
  const { data: models = {}, isError: modelOptionsError, isFetching: fetchingModels, refetch: refetchModels } = useQuery({ queryKey: ["ai-model-options"], queryFn: fetchModelOptions });

  const localModels=useQuery({queryKey:["ai-local-models"],queryFn:fetchLocalModels,refetchInterval:60000,retry:false});
  const executions=useQuery({queryKey:["ai-execution-status"],queryFn:fetchAiExecutionStatus,refetchInterval:3000,retry:false});
  const refresh = () => {
    queryClient.invalidateQueries({ queryKey: ["ai-providers"] });
    queryClient.invalidateQueries({ queryKey: ["ai-settings"] });
    queryClient.invalidateQueries({ queryKey: ["ai-routing"] });
    queryClient.invalidateQueries({ queryKey: ["ai-model-options"] });
  };

  // ---- add a provider ----
  const available = PROVIDER_TYPES.filter((p) => !providers.some((existing) => existing.providerType === p.type));
  const [chosenType, setChosenType] = useState<ProviderType | "">("");
  const [newKey, setNewKey] = useState("");
  const [newModel, setNewModel] = useState("");
  const [consent, setConsent] = useState(false);
  const [adding, setAdding] = useState(false);
  const [addError, setAddError] = useState<string | null>(null);

  const typeToAdd = available.find((p) => p.type === chosenType)?.type ?? available[0]?.type;
  const canAdd = !!typeToAdd && newKey.trim().length >= MIN_KEY_LENGTH && consent && !adding;

  async function handleAdd() {
    if (!typeToAdd || !canAdd) return;
    setAdding(true);
    setAddError(null);
    try {
      await createProvider({
        providerType: typeToAdd,
        apiKey: newKey.trim(),
        defaultModel: newModel.trim() || undefined,
        cloudConsent: consent,
      });
      setNewKey("");
      setNewModel("");
      setConsent(false);
      setChosenType("");
      refresh();
    } catch (error) {
      setAddError(apiErrorMessage(error, "Couldn't add that provider."));
    } finally {
      setAdding(false);
    }
  }

  // ---- replace a key / change the model override ----
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editKey, setEditKey] = useState("");
  const [editModel, setEditModel] = useState("");
  const [saving, setSaving] = useState(false);
  const [editError, setEditError] = useState<string | null>(null);

  function startEditing(provider: AiProvider) {
    setEditingId(provider.id);
    setEditKey("");
    setEditModel(provider.defaultModel ?? "");
    setEditError(null);
  }

  function stopEditing() {
    setEditingId(null);
    setEditKey("");
    setEditError(null);
  }

  async function handleSave(provider: AiProvider) {
    const changes: { apiKey?: string; defaultModel?: string } = {};
    if (editKey.trim()) changes.apiKey = editKey.trim();
    if (editModel.trim() !== (provider.defaultModel ?? "")) changes.defaultModel = editModel.trim();
    if (Object.keys(changes).length === 0) {
      stopEditing();
      return;
    }
    setSaving(true);
    setEditError(null);
    try {
      await updateProvider(provider.id, changes);
      stopEditing();
      refresh();
    } catch (error) {
      setEditError(apiErrorMessage(error, "Couldn't save those changes."));
    } finally {
      setSaving(false);
    }
  }

  // ---- everything that never carries a key can use react-query mutations ----
  const cloudMutation = useMutation({ mutationFn: setCloudEnabled, onSuccess: refresh });
  const enabledMutation = useMutation({
    mutationFn: ({ id, enabled }: { id: string; enabled: boolean }) => updateProvider(id, { enabled }),
    onSuccess: refresh,
  });
  const deleteMutation = useMutation({ mutationFn: deleteProvider, onSuccess: refresh });
  const pinMutation = useMutation({
    mutationFn: ({ task, providerId, modelId }: { task: AiTask; providerId: string | null; modelId: string | null }) =>
      setPin(task, providerId, modelId),
    onSuccess: refresh,
  });

  const [testingId, setTestingId] = useState<string | null>(null);
  const [testResults, setTestResults] = useState<Record<string, TestResult>>({});
  const [testErrors, setTestErrors] = useState<Record<string, string>>({});

  async function handleTest(id: string) {
    setTestingId(id);
    setTestErrors((prev) => ({ ...prev, [id]: "" }));
    try {
      const result = await testProvider(id);
      setTestResults((prev) => ({ ...prev, [id]: result }));
      refresh();
    } catch (error) {
      setTestErrors((prev) => ({ ...prev, [id]: apiErrorMessage(error, "Couldn't run the test.") }));
    } finally {
      setTestingId(null);
    }
  }

  function handleRemove(provider: AiProvider) {
    if (window.confirm(`Remove ${providerLabel(provider.providerType)}? Its stored key will be deleted.`)) {
      deleteMutation.mutate(provider.id);
    }
  }

  return (
    <section className="mb-10">
      <h2 className="text-sm font-semibold text-mist-300 uppercase tracking-wide mb-3">AI providers</h2>
      <p className="text-sm text-mist-300 mb-4">
        Add your own API keys and JobOS uses the best model for each task from the providers you add. If a
        model fails in Automatic mode it tries permitted alternatives. Explicit provider and model choices never silently switch to another provider. Your resume
        and job details are sent to a provider only while cloud use below is on. Keys are stored encrypted
        and are never shown again — only their last four characters.
      </p>

      {providers.length > 0 && (
        <label className="flex items-center gap-2 text-sm mb-4">
          <input
            type="checkbox"
            checked={settings?.cloudEnabled ?? false}
            disabled={cloudMutation.isPending}
            onChange={(e) => cloudMutation.mutate(e.target.checked)}
          />
          <span>
            Use my cloud providers
            <span className="block text-xs text-mist-300">
              Turn off to keep everything on the local model — nothing is sent to any provider, and your keys
              stay stored. Semantic embeddings use the configured local embedding model when enabled.
            </span>
          </span>
        </label>
      )}

      <div className="space-y-2 mb-6">
        {providers.map((provider) => {
          const result = testResults[provider.id];
          const testError = testErrors[provider.id];
          return (
            <div key={provider.id} className="rounded-lg border border-ink-700 bg-ink-900 px-4 py-3">
              <div className="flex items-start justify-between gap-4">
                <div>
                  <p className="text-sm font-medium">
                    {providerLabel(provider.providerType)}{" "}
                    <span className="text-mist-300 font-normal">· key ending {provider.keyLast4}</span>
                  </p>
                  <p className="text-xs text-mist-300 mt-0.5">
                    {provider.defaultModel ? `Provider default: ${provider.defaultModel}` : "JobOS chooses the model per task"}{" "}
                    · {describeLastTest(provider)}
                  </p>
                </div>
                <div className="flex items-center gap-3 shrink-0">
                  <label className="flex items-center gap-1 text-xs text-mist-300">
                    <input
                      type="checkbox"
                      checked={provider.enabled}
                      disabled={enabledMutation.isPending}
                      onChange={(e) => enabledMutation.mutate({ id: provider.id, enabled: e.target.checked })}
                    />
                    Enabled
                  </label>
                  <button onClick={() => handleTest(provider.id)} disabled={testingId === provider.id} className={linkButton}>
                    {testingId === provider.id ? "Testing…" : "Test"}
                  </button>
                  <button onClick={() => startEditing(provider)} className={linkButton}>
                    Replace key
                  </button>
                  <button
                    onClick={() => handleRemove(provider)}
                    disabled={deleteMutation.isPending}
                    className="text-xs text-red-500 hover:text-red-400 disabled:opacity-60"
                  >
                    Remove
                  </button>
                </div>
              </div>

              {result && (
                <p className={`text-xs mt-2 ${result.status === "OK" ? "text-green-500" : "text-red-500"}`}>
                  {result.message}
                </p>
              )}
              {testError && <p className="text-xs mt-2 text-red-500">{testError}</p>}

              {editingId === provider.id && (
                <div className="mt-3 border-t border-ink-700 pt-3">
                  <div className="grid grid-cols-2 gap-3 mb-3">
                    <input
                      type="password"
                      autoComplete="new-password"
                      autoCapitalize="off"
                      spellCheck={false}
                      value={editKey}
                      onChange={(e) => setEditKey(e.target.value)}
                      placeholder="New API key (leave blank to keep the current one)"
                      aria-label="New API key"
                      className={inputClass}
                    />
                    <input
                      value={editModel}
                      onChange={(e) => setEditModel(e.target.value)}
                      placeholder="Model override (blank = let JobOS choose)"
                      aria-label="Model override"
                      className={inputClass}
                    />
                  </div>
                  {editError && <p className="text-xs text-red-500 mb-2">{editError}</p>}
                  <div className="flex gap-3">
                    <button
                      onClick={() => handleSave(provider)}
                      disabled={saving}
                      className="rounded-lg bg-signal-400 px-3 py-1.5 text-xs font-semibold text-ink-950 hover:bg-signal-500 disabled:opacity-60"
                    >
                      {saving ? "Saving…" : "Save"}
                    </button>
                    <button onClick={stopEditing} className={linkButton}>
                      Cancel
                    </button>
                  </div>
                </div>
              )}
            </div>
          );
        })}
        {providers.length === 0 && (
          <p className="text-sm text-mist-300">No providers yet — everything runs on the local model.</p>
        )}
      </div>

      {available.length > 0 ? (
        <div className="rounded-lg border border-ink-700 p-4 mb-6">
          <h3 className="text-sm font-medium mb-3">Add a provider</h3>
          <div className="grid grid-cols-2 gap-3 mb-3">
            <select
              value={typeToAdd}
              onChange={(e) => setChosenType(e.target.value as ProviderType)}
              aria-label="Provider"
              className={inputClass}
            >
              {available.map((p) => (
                <option key={p.type} value={p.type}>
                  {p.label}
                </option>
              ))}
            </select>
            <input
              type="password"
              autoComplete="new-password"
              autoCapitalize="off"
              spellCheck={false}
              value={newKey}
              onChange={(e) => setNewKey(e.target.value)}
              placeholder="API key"
              aria-label="API key"
              className={inputClass}
            />
            <input
              value={newModel}
              onChange={(e) => setNewModel(e.target.value)}
              placeholder="Model override (optional — blank lets JobOS choose)"
              aria-label="Model override"
              className={`${inputClass} col-span-2`}
            />
          </div>
          <label className="flex items-start gap-2 text-xs text-mist-300 mb-3">
            <input type="checkbox" checked={consent} onChange={(e) => setConsent(e.target.checked)} className="mt-0.5" />
            <span>
              I understand that my resume and job details will be sent to{" "}
              {typeToAdd ? providerLabel(typeToAdd) : "this provider"} whenever a feature needs AI and cloud use
              is on.
            </span>
          </label>
          {addError && <p className="text-xs text-red-500 mb-2">{addError}</p>}
          <button
            onClick={handleAdd}
            disabled={!canAdd}
            className="rounded-lg bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950 hover:bg-signal-500 disabled:opacity-60"
          >
            {adding ? "Adding…" : "Add provider"}
          </button>
        </div>
      ) : (
        <p className="text-xs text-mist-300 mb-6">You've added every provider JobOS supports.</p>
      )}

      <div className="rounded-lg border border-ink-700 bg-ink-900/30 p-4">
        <h3 className="text-sm font-semibold mb-1">AI model per task</h3>
        <p className="text-xs text-mist-300 mb-3">
          Each task has its own saved route. Automatic permits fallback. A selected cloud provider limits execution to that provider; entering an exact model prevents model switching. Local-only uses your installed Ollama model. Turning cloud use off always keeps data local.
          The status below reports real recent inference attempts, not estimated progress.
        </p>
        {!settings?.cloudEnabled && (
          <p className="mb-3 text-xs text-amber-300" role="status">
            Cloud use is off. Saved cloud preferences will not be used until you enable it.
          </p>
        )}
        {routingError && <p role="alert" className="mb-3 text-xs text-red-400">Could not load model preferences. <button className={linkButton} onClick={() => refetchRouting()}>Retry</button></p>}
        <div className="mb-3 flex flex-wrap items-center gap-3 text-xs text-mist-300">
          <button type="button" className={linkButton} disabled={fetchingModels} onClick={() => refetchModels()}>
            {fetchingModels ? "Loading model inventory..." : "Reload model inventory"}
          </button>
          <span>Inventory is refreshed automatically every 30 minutes when used. Listed models still require inference access.</span>
        </div>
        {modelOptionsError && <p className="mb-3 text-xs text-amber-300">Model suggestions unavailable. You can still enter an exact model ID.</p>}
        {pinMutation.isError && <p role="alert" className="mb-3 text-xs text-red-400">{apiErrorMessage(pinMutation.error, "Couldn't save the model preference.")}</p>}
        {pinMutation.isSuccess && <p role="status" className="mb-3 text-xs text-green-300">Model preference saved.</p>}
        {executions.isError && <p className="mb-3 text-xs text-amber-300" role="status">Execution status is unavailable. <button className={linkButton} onClick={()=>executions.refetch()}>Retry</button></p>}
        {localModels.isError && <p className="mb-3 text-xs text-amber-300">Local model inventory unavailable. Check Ollama.</p>}
        <div className="grid gap-3 lg:grid-cols-2">
          {routing.map((row) => (
            <TaskModelRow key={row.task + ":" + (row.providerId ?? "") + ":" + (row.modelId ?? "")}
              row={row} providers={providers} models={models} localModels={localModels.data} execution={executions.data?.find(e=>e.task===row.task)} pending={pinMutation.isPending}
              onSave={(providerId, modelId) => pinMutation.mutate({ task: row.task, providerId, modelId })} />
          ))}
          <div className="rounded border border-ink-700 p-3">
            <p className="text-sm font-medium">Semantic embeddings</p>
            <p className="mt-1 text-xs text-mist-300">Fixed local embedding model for compatibility with existing ATS vectors. Not independently selectable.</p>
          </div>
        </div>
        {!providers.some((p) => p.enabled) && <p className="mt-3 text-xs text-mist-300">Add and enable a cloud provider above to choose its models.</p>}
      </div>
    </section>
  );
}

/** Local draft only; the server response resets this row after a successful save. */
function TaskModelRow({ row, providers, models, localModels, execution, pending, onSave }: {
  row: TaskRouting;
  providers: AiProvider[];
  localModels?:{defaultModel:string;models:string[]};
  execution?:AiTaskStatus;
  models: Partial<Record<ProviderType, string[]>>;
  pending: boolean;
  onSave: (providerId: string | null, modelId: string | null) => void;
}) {
  const [providerId, setProviderId] = useState(row.providerId ?? "");
  const [model, setModel] = useState(row.modelId ?? "");
  const provider = providers.find((p) => p.id === providerId);
  const local=providerId===LOCAL_AI_PROVIDER;
  const suggestions = [...new Set([...(local ? localModels?.models??[] : provider ? models[provider.providerType] ?? [] : []),
    ...(provider?.defaultModel ? [provider.defaultModel] : [])])];
  const label = TASK_LABELS[row.task] ?? row.task;
  const normalized = model.trim();
  const valid = !normalized || /^[A-Za-z0-9._:/-]{1,100}$/.test(normalized);
  const changed = providerId !== (row.providerId ?? "") || normalized !== (row.modelId ?? "");
  return (
    <div className="rounded border border-ink-700 p-3">
      <div className="flex flex-wrap items-center justify-between gap-2 mb-2">
        <span className="text-sm font-medium">{label}</span>
        <span className="text-xs text-mist-300">{row.modelId ? row.modelId : row.providerType ? providerLabel(row.providerType) + " · automatic model" : "Automatic"}</span>
      </div>
      <div className="grid gap-2 sm:grid-cols-2">
        <label className="text-xs text-mist-300">
          Provider
          <select aria-label={"Preferred provider for " + label}
            className={inputClass + " mt-1 w-full"} value={providerId} disabled={pending}
            onChange={(e) => { setProviderId(e.target.value); setModel(""); }}>
            <option value="">Automatic (fallback allowed)</option>
            <option value={LOCAL_AI_PROVIDER}>Local only (Ollama)</option>
            {providers.map((p) => <option key={p.id} value={p.id} disabled={!p.enabled}>
              {providerLabel(p.providerType)}{p.enabled ? "" : " (disabled)"}
            </option>)}
          </select>
        </label>
        <label className="text-xs text-mist-300">
          Model
          <input aria-label={"Preferred model for " + label} list={"models-" + row.task}
            className={inputClass + " mt-1 w-full disabled:opacity-50"} maxLength={100}
            disabled={pending || !providerId || (!local&&!provider?.enabled)} value={model}
            placeholder={local ? localModels?.defaultModel??"Installed local model" : providerId ? "Automatic or exact model ID" : "Best available automatically"}
            onChange={(e) => setModel(e.target.value)} />
          <datalist id={"models-" + row.task}>
            {suggestions.map((id) => <option key={id} value={id} />)}
          </datalist>
        </label>
      </div>
      <p className="text-xs text-mist-300 mt-2">
        {local ? "No cloud request for this task. Leave blank to use the configured local chat model." : providerId ? "Exact model: no fallback. Blank model: rank models only within this provider." : "Automatic mode may fall back to a different permitted model or local AI."}
      </p>
      <div className="mt-3 rounded border border-ink-700 bg-ink-950 p-2 text-xs">
        <div className="flex flex-wrap items-center justify-between gap-2"><span className="text-mist-300">Last actual inference</span><span className={execution?.state==="FAILED"?"text-red-400":execution?.state==="SUCCEEDED"?"text-green-400":"text-mist-200"}>{execution?.state??"Not run yet"}</span></div>
        {execution&&<><p className="mt-1 break-all font-mono">{execution.provider??"Resolving"} {execution.model??""}</p><p className="mt-1 text-mist-300">{execution.policy.replace(/_/g," ")} · Attempt {execution.attempt} · {new Date(execution.updatedAt).toLocaleTimeString()}</p>{execution.reason&&<p className="mt-1 text-amber-300">Reason: {execution.reason.replace(/_/g," ")}</p>}</>}
      </div>
      {!valid && <p className="text-xs text-red-400 mt-1">Enter a valid model ID without spaces.</p>}
      <div className="flex gap-3 mt-2">
        <button type="button" disabled={pending || !changed || !valid || (!!providerId && !local && !provider?.enabled)}
          className="rounded bg-signal-400 px-3 py-1.5 text-xs font-semibold text-ink-950 disabled:opacity-50"
          onClick={() => onSave(providerId || null, providerId ? normalized || null : null)}>Save preference</button>
        {(row.providerId || providerId) && <button type="button" disabled={pending} className={linkButton}
          onClick={() => { setProviderId(""); setModel(""); if (row.providerId) onSave(null, null); }}>Use default</button>}
      </div>
    </div>
  );
}
