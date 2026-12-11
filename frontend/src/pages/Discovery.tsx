import CompanyWatches from "./CompanyWatches";
import { useEffect, useMemo, useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  connectApify, createDiscoverySource, deleteDiscoverySource, disconnectApify, fetchApifyStatus, prepareFallbackActor,
  fetchDiscoveryRuns, fetchDiscoverySources, inspectApifyActor, previewDiscoverySource, searchApifyActors,
  runDiscoverySource, updateDiscoverySource, fetchRelatedJobTitles, fetchTargetTitles, saveTargetTitles, type ApifyActorInspection, type ApifyInputProperty, type ApifyStoreActor, type DiscoverySource,
} from "../api/discovery";
import { apiErrorMessage } from "../api/errors";

const PORTALS: { value: DiscoverySource["portal"]; label: string; acknowledgement: boolean }[] = [
  { value: "LINKEDIN", label: "LinkedIn", acknowledgement: true },
  { value: "NAUKRI", label: "Naukri", acknowledgement: true },
  { value: "WELLFOUND", label: "Wellfound", acknowledgement: true },
  { value: "INSTAHYRE", label: "Instahyre", acknowledgement: true },
  { value: "OTHER", label: "Other public source", acknowledgement: false },
];

const RUNNING = ["REQUESTED", "RUNNING", "FETCHING"];
const SCORING_IN_PROGRESS = ["PENDING", "RUNNING"];
const isDiscoveryRunActive = (run: { status: string }) =>
  RUNNING.includes(run.status);
const isScoringInProgress = (run: { preview: boolean; scoringStatus: string }) =>
  !run.preview && SCORING_IN_PROGRESS.includes(run.scoringStatus);

export default function Discovery() {
  const queryClient = useQueryClient();
  const [token, setToken] = useState("");
  const [label, setLabel] = useState("");
  const [portal, setPortal] = useState<DiscoverySource["portal"]>("OTHER");
  const [actorId, setActorId] = useState("");
  const [actorSearchTerm, setActorSearchTerm] = useState("");
  const [targetTitle, setTargetTitle] = useState("");
  const [relatedTitles, setRelatedTitles] = useState<string[]>([]);
  const [actorSearchResults, setActorSearchResults] = useState<ApifyStoreActor[]>([]);
  const [actorInspection, setActorInspection] = useState<ApifyActorInspection | null>(null);
  const [inputJson, setInputJson] = useState("{}");
  const [acknowledged, setAcknowledged] = useState(false);
  const [error, setError] = useState("");
  const [mappingDrafts, setMappingDrafts] = useState<Record<string, string>>({});
  const previousRunStatuses = useRef<Map<string, string>>(new Map());
  const previousScoringStatuses = useRef<Map<string, string>>(new Map());
  const locallyStartedImports = useRef<Set<string>>(new Set());
  const initializedRunHistory = useRef(false);
  const selectedPortal = useMemo(() => PORTALS.find((p) => p.value === portal)!, [portal]);

  const targets = useQuery({ queryKey: ["target-titles"], queryFn: fetchTargetTitles });
  const [editedTitles, setEditedTitles] = useState<string | null>(null);
  const targetText = editedTitles ?? (targets.data ?? []).join("\n");
  const selectedTitles = targetText.split("\n").map(title => title.trim()).filter(Boolean);
  const saveTargets = useMutation({
    mutationFn: saveTargetTitles,
    onSuccess: (titles) => {
      queryClient.setQueryData(["target-titles"], titles);
      setEditedTitles(null);
      void queryClient.invalidateQueries({ queryKey: ["job-catalog"] });
      void queryClient.invalidateQueries({ queryKey: ["career-os-overview"] });
    },
  });
  const statusQuery = useQuery({ queryKey: ["apify-status"], queryFn: fetchApifyStatus });
  const sourcesQuery = useQuery({ queryKey: ["discovery-sources"], queryFn: fetchDiscoverySources });
  const sourceIds = sourcesQuery.data?.map((source) => source.id) ?? [];
  const runsQuery = useQuery({
    queryKey: ["discovery-runs", sourceIds],
    queryFn: async () => (await Promise.all(sourceIds.map((id) => fetchDiscoveryRuns(id)))).flat(),
    enabled: sourceIds.length > 0,
    refetchInterval: (query) => {
      if (query.state.data?.some(isDiscoveryRunActive)) return 3000;
      if (query.state.data?.some(isScoringInProgress)) return 30000;
      return sourcesQuery.data?.some((source) => source.enabled) ? 30000 : false;
    },
  });

  const refresh = () => {
    queryClient.invalidateQueries({ queryKey: ["apify-status"] });
    queryClient.invalidateQueries({ queryKey: ["discovery-sources"] });
    queryClient.invalidateQueries({ queryKey: ["discovery-runs"] });
  };

  // A completed import changes the canonical Jobs catalogue and downstream career metrics.
  // Track active->terminal transitions so scheduled runs and user-triggered runs both refresh
  // the same views, without forcing a page reload or repeatedly invalidating old history.
  useEffect(() => {
    if (!runsQuery.data) return;
    let importedRunCompleted = false;
    let scoringCompleted = false;
    for (const run of runsQuery.data) {
      const previous = previousRunStatuses.current.get(run.id);
      const previousScoring = previousScoringStatuses.current.get(run.id);
      const isNewRunSinceLastRefresh = initializedRunHistory.current && previous == null;
      const becameTerminal = previous != null && RUNNING.includes(previous) && !RUNNING.includes(run.status);
      const scoringBecameTerminal = previousScoring != null && SCORING_IN_PROGRESS.includes(previousScoring)
        && !SCORING_IN_PROGRESS.includes(run.scoringStatus);
      const wasStartedHere = locallyStartedImports.current.has(run.id);
      if (!run.preview && run.status === "SUCCEEDED" &&
          (becameTerminal || (isNewRunSinceLastRefresh && !RUNNING.includes(run.status)) || wasStartedHere)) {
        importedRunCompleted = true;
        locallyStartedImports.current.delete(run.id);
      } else if (!run.preview && !RUNNING.includes(run.status)) {
        locallyStartedImports.current.delete(run.id);
      }
      if (!run.preview && run.status === "SUCCEEDED" && scoringBecameTerminal) {
        scoringCompleted = true;
      }
      previousRunStatuses.current.set(run.id, run.status);
      previousScoringStatuses.current.set(run.id, run.scoringStatus);
    }
    initializedRunHistory.current = true;
    if (importedRunCompleted || scoringCompleted) {
      void Promise.all([
        queryClient.invalidateQueries({ queryKey: ["job-catalog"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
        queryClient.invalidateQueries({ queryKey: ["applications"] }),
        queryClient.invalidateQueries({ queryKey: ["career-os-overview"] }),
      ]);
    }
  }, [runsQuery.data, queryClient]);

  const connectMutation = useMutation({
    mutationFn: () => connectApify(token),
    onSuccess: () => { setToken(""); refresh(); },
    onError: (e) => setError(apiErrorMessage(e, "Could not connect Apify. Check the token and account permissions.")),
  });
  const disconnectMutation = useMutation({
    mutationFn: disconnectApify,
    onSuccess: refresh,
    onError: (e) => setError(apiErrorMessage(e, "Could not disconnect Apify.")),
  });
  const fallbackMutation = useMutation({
    mutationFn: async (title: string) => {
      const titles = await fetchRelatedJobTitles(title);
      const actor = await prepareFallbackActor();
      const input = { jobTitles: titles, boards: ["stripe", "cloudflare"], maxItems: 50 };
      const sourceLabel = ("Greenhouse: " + title.trim()).slice(0, 100);
      const sources = await fetchDiscoverySources();
      const source = sources.find(item => item.actorId === actor.actorId && item.label === sourceLabel)
        ?? await createDiscoverySource({ label: sourceLabel, portal: "OTHER", actorId: actor.actorId, input, maxItems: 50,
          intervalMinutes: 1440, acknowledged: false });
      refresh();
      const recent = await fetchDiscoveryRuns(source.id);
      if (!recent.some(run => !run.preview && isDiscoveryRunActive(run))) {
        await runDiscoverySource(source.id, !source.previewedAt);
      }
      return { titles, actor, input: source.input, sourceLabel };
    },
    onSuccess: ({ titles, actor, input, sourceLabel }) => {
      setPortal("OTHER");
      setLabel(sourceLabel);
      setActorId(actor.actorId);
      setActorInspection(actor);
      setRelatedTitles(titles);
      setInputJson(JSON.stringify(input, null, 2));
      setError("");
      refresh();
    },
    onError: e => setError(apiErrorMessage(e, "Could not prepare the private Greenhouse actor.")),
  });
  const actorSearchMutation = useMutation({
    mutationFn: (query: string) => searchApifyActors(query, 12),
    onSuccess: (results) => {
      setActorSearchResults(results);
      setError(results.length || targetTitle.trim().length >= 2 ? "" : "Enter a target job title to prepare a private fallback actor.");
      if (!results.length && targetTitle.trim().length >= 2) fallbackMutation.mutate(targetTitle.trim());
    },
    onError: (e) => {
      setActorSearchResults([]);
      setError(apiErrorMessage(e, "Could not search Apify Store. Check your Apify connection and retry."));
    },
  });
  const titleSuggestionMutation = useMutation({
    mutationFn: fetchRelatedJobTitles,
    onSuccess: setRelatedTitles,
    onError: (e) => setError(apiErrorMessage(e, "Could not suggest related job titles.")),
  });

  const inspectMutation = useMutation({
    mutationFn: (id: string) => inspectApifyActor(normalizeActorInput(id)),
    onSuccess: (inspection) => {
      setActorInspection(inspection);
      setActorId(inspection.actorId);
      setError(inspection.deprecated
        ? "This Actor is marked deprecated by its owner. Choose a maintained alternative before scheduling imports."
        : "");
      if (inspection.exampleInput && typeof inspection.exampleInput === "object" && !Array.isArray(inspection.exampleInput)) {
        const defaults = Object.fromEntries(Object.entries(inspection.inputSchema?.properties ?? {})
          .filter(([, property]) => property.default !== undefined)
          .map(([key, property]) => [key, property.default]));
        setInputJson(JSON.stringify({ ...defaults, ...inspection.exampleInput }, null, 2));
      }
    },
    onError: (e) => {
      setActorInspection(null);
      setError(apiErrorMessage(e, "Could not inspect this Actor. Verify the Store URL and Apify access."));
    },
  });

  const updateActorInputProperty = (key: string, value: unknown) => {
    let current: Record<string, unknown> = {};
    try {
      const parsed: unknown = JSON.parse(inputJson);
      if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) current = parsed as Record<string, unknown>;
    } catch {
      setError("The advanced input JSON is invalid. Correct it before editing individual fields.");
      return;
    }
    const next = { ...current, [key]: value };
    setInputJson(JSON.stringify(next, null, 2));
    setError("");
  };

  const actorInputValue = (key: string): unknown => {
    try {
      const parsed: unknown = JSON.parse(inputJson);
      return parsed && typeof parsed === "object" && !Array.isArray(parsed)
        ? (parsed as Record<string, unknown>)[key]
        : undefined;
    } catch {
      return undefined;
    }
  };

  const renderActorInputProperty = (key: string, property: ApifyInputProperty) => {
    const current = actorInputValue(key);
    const required = actorInspection?.inputSchema?.required?.includes(key) ?? false;
    const labelText = property.title || key;
    if (property.enum?.length) {
      return <label key={key} className="block space-y-1 text-xs text-mist-300">
        <span>{labelText}{required ? " *" : ""}</span>
        <select value={current == null ? "" : String(current)} onChange={(event) => {
          const selected = property.enum?.find((item) => String(item) === event.target.value);
          updateActorInputProperty(key, selected ?? event.target.value);
        }} className="w-full rounded-lg border border-ink-700 bg-ink-950 px-3 py-2 text-sm text-mist-100">
          {!required && <option value="">Use Actor default</option>}
          {property.enum.map((option) => <option key={String(option)} value={String(option)}>{String(option)}</option>)}
        </select>
        {property.description && <span className="block text-mist-400">{property.description}</span>}
      </label>;
    }
    if (property.type === "boolean") {
      return <label key={key} className="flex items-center gap-2 text-xs text-mist-300">
        <input type="checkbox" checked={current === true} onChange={(event) => updateActorInputProperty(key, event.target.checked)} />
        <span>{labelText}{required ? " *" : ""}</span>
        {property.description && <span className="text-mist-400">— {property.description}</span>}
      </label>;
    }
    if (property.type === "array" && ["string", "integer", "number"].includes(property.items?.type ?? "")) {
      const values = Array.isArray(current) ? current : [];
      return <label key={key} className="block space-y-1 text-xs text-mist-300">
        <span>{labelText}{required ? " *" : ""} <span className="text-mist-400">(one value per line)</span></span>
        <textarea rows={3} value={values.join("\n")} onChange={(event) => updateActorInputProperty(key, event.target.value.split(/\r?\n/).map((value) => value.trim()).filter(Boolean).map((value) =>
          property.items?.type === "integer" ? Number.parseInt(value, 10) : property.items?.type === "number" ? Number(value) : value))}
          className="w-full rounded-lg border border-ink-700 bg-ink-950 px-3 py-2 text-sm text-mist-100" />
        {property.description && <span className="block text-mist-400">{property.description}</span>}
      </label>;
    }
    if (property.type === "string" || property.type === "integer" || property.type === "number") {
      const numeric = property.type === "integer" || property.type === "number";
      return <label key={key} className="block space-y-1 text-xs text-mist-300">
        <span>{labelText}{required ? " *" : ""}</span>
        <input type={numeric ? "number" : "text"} min={property.minimum} max={property.maximum}
          step={property.type === "integer" ? 1 : "any"} value={current == null ? "" : String(current)}
          onChange={(event) => updateActorInputProperty(key, numeric
            ? (event.target.value === "" ? undefined : Number(event.target.value))
            : event.target.value)}
          className="w-full rounded-lg border border-ink-700 bg-ink-950 px-3 py-2 text-sm text-mist-100" />
        {property.description && <span className="block text-mist-400">{property.description}</span>}
      </label>;
    }
    return <p key={key} className="text-xs text-mist-400">{labelText}: configure this advanced field in Actor Input JSON.</p>;
  };

  const createMutation = useMutation({
    mutationFn: () => {
      setError("");
      let input: unknown;
      try { input = JSON.parse(inputJson); } catch { throw new Error("Actor input must be valid JSON."); }
      const normalizedActorId = normalizeActorInput(actorId);
      if (!normalizedActorId) throw new Error("Enter an Apify Actor name or paste its Store URL.");
      return createDiscoverySource({ label, portal, actorId: normalizedActorId, input, maxItems: 50, intervalMinutes: 1440, acknowledged });
    },
    onSuccess: () => { setLabel(""); setActorId(""); setActorInspection(null); setInputJson("{}"); setAcknowledged(false); refresh(); },
    onError: (e) => setError(apiErrorMessage(e, "Could not create this source. Check its label and Actor configuration.")),
  });

  const deleteMutation = useMutation({
    mutationFn: deleteDiscoverySource,
    onSuccess: refresh,
    onError: (e) => setError(apiErrorMessage(e, "Could not delete this source.")),
  });
  const enableMutation = useMutation({
    mutationFn: ({ sourceId, enabled }: { sourceId: string; enabled: boolean }) => updateDiscoverySource(sourceId, { enabled }),
    onSuccess: refresh,
    onError: (e) => setError(apiErrorMessage(e, "Could not update the source schedule.")),
  });
  const mappingMutation = useMutation({
    mutationFn: ({ sourceId, fieldMapping }: { sourceId: string; fieldMapping: unknown }) =>
      updateDiscoverySource(sourceId, { fieldMapping }),
    onSuccess: (_source, variables) => {
      setMappingDrafts((drafts) => {
        const next = { ...drafts };
        delete next[variables.sourceId];
        return next;
      });
      setError("");
      refresh();
    },
    onError: (e) => setError(apiErrorMessage(e, "Could not save the field mapping. Check the JSON paths.")),
  });
  const previewMutation = useMutation({
    mutationFn: previewDiscoverySource,
    onSuccess: refresh,
    onError: (e) => setError(apiErrorMessage(e, "Preview could not be started. Check the source configuration.")),
  });
  const runMutation = useMutation({
    mutationFn: (sourceId: string) => runDiscoverySource(sourceId),
    onSuccess: (run) => {
      locallyStartedImports.current.add(run.id);
      previousRunStatuses.current.set(run.id, run.status);
      refresh();
    },
    onError: (e) => setError(apiErrorMessage(e, "Import could not be started. Check the source is enabled and previewed.")),
  });

  const applySuggestedMapping = (sourceId: string, run: NonNullable<typeof runsQuery.data>[number]) => {
    const suggestions = run.fieldMappingSuggestions ?? {};
    const mapping = Object.fromEntries(Object.entries(suggestions).map(([field, suggestion]) => [field, suggestion.path]));
    setMappingDrafts((drafts) => ({ ...drafts, [sourceId]: JSON.stringify(mapping, null, 2) }));
  };

  const normalizeActorInput = (value: string) => {
    const trimmed = value.trim();
    if (!trimmed) return "";
    try {
      const url = new URL(trimmed);
      if (url.hostname === "apify.com" || url.hostname === "www.apify.com") {
        const segments = url.pathname.split("/").filter(Boolean);
        if (segments.length >= 2) return `${segments[0]}/${segments[1]}`;
      }
    } catch {
      // A plain owner/actor identifier is also accepted. Backend validation is authoritative.
    }
    return trimmed;
  };

  const handleActorSearch = (event: React.FormEvent) => {
    event.preventDefault();
    if (actorSearchTerm.trim().length >= 2) {
      actorSearchMutation.mutate(actorSearchTerm.trim());
    }
  };

  const saveMapping = (sourceId: string, source: DiscoverySource) => {
    let fieldMapping: unknown;
    try {
      fieldMapping = JSON.parse(mappingDrafts[sourceId] ?? JSON.stringify(source.fieldMapping ?? {}, null, 2));
    } catch {
      setError("Field mapping must be valid JSON.");
      return;
    }
    mappingMutation.mutate({ sourceId, fieldMapping });
  };

  return (
    <div className="min-h-screen bg-ink-950 text-mist-100">
      <main className="mx-auto max-w-5xl px-6 py-8 space-y-8">
        <div>
          <h1 className="font-display text-2xl font-semibold">Find jobs from websites</h1>
          <p className="mt-1 text-sm text-mist-300">Connect your Apify account, add a job source, then preview it before importing. A preview never imports jobs. Enable the schedule only after the preview looks right. Actor usage may incur charges on your Apify account.</p>
        </div>

        <CompanyWatches />

        <section className="rounded-xl border border-ink-700 bg-ink-900 p-5 space-y-4">
          <div className="flex items-center justify-between gap-4">
            <div><h2 className="font-semibold">Apify connection</h2><p className="text-xs text-mist-300 mt-1">Your token is encrypted and never displayed again.</p></div>
            {statusQuery.isLoading ? <span className="text-xs text-mist-400">Checking connection…</span> : statusQuery.data?.connected ? <span className="text-xs text-green-400">Connected · @{statusQuery.data.username} · ending {statusQuery.data.tokenLast4}</span> : <span className="text-xs text-yellow-400">Not connected</span>}
          {statusQuery.isError && <p role="alert" className="text-xs text-red-300">{apiErrorMessage(statusQuery.error, "Could not check the Apify connection.")}</p>}
          </div>
          {statusQuery.data?.connected ? (
            <button onClick={() => disconnectMutation.mutate()} disabled={disconnectMutation.isPending} className="rounded-lg border border-red-500/40 px-4 py-2 text-sm text-red-400">Disconnect Apify</button>
          ) : (
            <div className="flex flex-col sm:flex-row gap-2">
              <input type="password" value={token} onChange={(e) => setToken(e.target.value)} placeholder="Paste Apify API token" className="flex-1 rounded-lg border border-ink-700 bg-ink-950 px-3 py-2 text-sm" />
              <button onClick={() => connectMutation.mutate()} disabled={!token.trim() || connectMutation.isPending} className="rounded-lg bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950 disabled:opacity-50">{connectMutation.isPending ? "Checking…" : "Connect account"}</button>
            </div>
          )}
        </section>

        <section className="rounded-xl border border-ink-700 bg-ink-900 p-5 space-y-3">
          <div><h2 className="font-semibold">Job-title search strategy</h2><p className="mt-1 text-xs text-mist-300">Enter your target once, then use related titles in an Actor’s search/title input. JobOS keeps your original title and suggests only close alternatives.</p></div>
          <div className="flex flex-col gap-2 sm:flex-row"><input value={targetTitle} onChange={(event) => setTargetTitle(event.target.value)} placeholder="e.g. Java Developer" className="min-w-0 flex-1 rounded-lg border border-ink-700 bg-ink-950 px-3 py-2 text-sm text-mist-100" /><button type="button" onClick={() => titleSuggestionMutation.mutate(targetTitle)} disabled={targetTitle.trim().length < 2 || titleSuggestionMutation.isPending} className="rounded-lg border border-signal-400/40 px-4 py-2 text-sm text-signal-300 disabled:opacity-40">{titleSuggestionMutation.isPending ? "Suggesting…" : "Suggest titles"}</button></div>
          {relatedTitles.length > 0 && <div className="flex flex-wrap gap-2">{relatedTitles.map((title) => <button key={title} type="button" onClick={() => {
            const normalize = (value: string) => value.toLowerCase().replace(/[-_\s]+/g, " ").trim();
            const fields = Object.entries(actorInspection?.inputSchema?.properties ?? {}).flatMap(([key, property]) => {
              if (!/^(roles?|jobTitles?|titles?|searchTerms?|keywords?|queries|query)$/i.test(key)) return [];
              const array = property.type === "array" && property.items?.type === "string";
              if (!array && property.type !== "string") return [];
              const options = array ? property.items?.enum : property.enum;
              const value = options ? options.find(option => typeof option === "string" && normalize(option) === normalize(title)) : title;
              return typeof value === "string" ? [{ key, array, value }] : [];
            });
            const entry = fields.find(field => field.array) ?? fields[0];
            if (!entry) { setError("Inspect an Actor with a title or keyword field, or enter your chosen titles in its advanced input."); return; }
            const { key, array, value } = entry;
            const current = actorInputValue(key);
            updateActorInputProperty(key, array ? [...new Set([...(Array.isArray(current) ? current : []), value])] : value);
          }} className="rounded-full border border-ink-700 px-3 py-1 text-xs text-mist-200 hover:border-signal-400">{title}</button>)}</div>}
          <label className="block text-sm">Target roles for Jobs and Beast Mode
            <textarea className="mt-1 block w-full rounded border border-ink-700 bg-ink-950 p-2"
              value={targetText} disabled={!targets.isSuccess || saveTargets.isPending}
              onChange={event => setEditedTitles(event.target.value)} rows={3} />
          </label>
          <p className="text-xs text-mist-300">Enter one role per line. Saving applies to existing and future postings. Clear all roles to show all titles that meet the ATS minimum.</p>
          {relatedTitles.length > 0 && <div className="flex flex-wrap gap-2">{relatedTitles.map(title =>
            <button key={title} type="button" disabled={!targets.isSuccess || saveTargets.isPending ||
              selectedTitles.some(value => value.toLowerCase() === title.toLowerCase())}
              onClick={() => setEditedTitles([...selectedTitles, title].join("\n"))}
              className="rounded border border-ink-700 px-2 py-1 text-xs disabled:opacity-40">Add {title} to target roles</button>
          )}</div>}
          <button type="button" disabled={!targets.isSuccess || editedTitles === null || saveTargets.isPending}
            onClick={() => saveTargets.mutate(selectedTitles)}
            className="rounded bg-signal-400 px-3 py-2 text-sm text-ink-950 disabled:opacity-40">Save target roles</button>
          {saveTargets.isSuccess && editedTitles === null && <p role="status">Target roles saved.</p>}
          {(targets.isError || saveTargets.isError) && <p role="alert">{apiErrorMessage(targets.error ?? saveTargets.error, "Could not load or save your target roles.")}</p>}
        </section>

        <section className="rounded-xl border border-ink-700 bg-ink-900 p-5 space-y-4">
          <div>
            <h2 className="font-semibold">Find a job-search Actor</h2>
            <p className="mt-1 text-xs text-mist-300">Search the Apify Store using ordinary words such as “job search”, “Naukri jobs” or “LinkedIn jobs”. Review each Actor and its pricing before selecting it. Store results are supplied by Apify and are not endorsements by JobOS.</p>
          </div>
          <form className="flex flex-col gap-2 sm:flex-row" onSubmit={handleActorSearch}>
            <input value={actorSearchTerm} onChange={(event) => setActorSearchTerm(event.target.value)} minLength={2} maxLength={100}
              placeholder="Search job scrapers, e.g. Naukri jobs India" className="min-w-0 flex-1 rounded-lg border border-ink-700 bg-ink-950 px-3 py-2 text-sm text-mist-100" />
            <button type="submit" disabled={!statusQuery.data?.connected || actorSearchTerm.trim().length < 2 || actorSearchMutation.isPending || fallbackMutation.isPending}
              className="rounded-lg border border-signal-400/40 px-4 py-2 text-sm text-signal-300 disabled:opacity-40">
              {actorSearchMutation.isPending ? "Searching Store…" : "Search Apify Store"}
            </button>
          </form>
          <p className="text-xs text-mist-300">With a target title entered, an empty search creates or reuses a private actor and imports matching jobs from Stripe and Cloudflare’s public Greenhouse boards. JobOS validates the first dataset before importing it. Apify build and run charges may apply.</p>
          {fallbackMutation.isPending && <p role="status">Preparing the fallback source and starting its import…</p>}
          {actorSearchMutation.isSuccess && !actorSearchResults.length && !fallbackMutation.isPending && <button type="button" disabled={targetTitle.trim().length < 2} onClick={() => fallbackMutation.mutate(targetTitle.trim())}>Use private Greenhouse actor</button>}
          {!statusQuery.data?.connected && <p className="text-xs text-amber-300">Connect your Apify account above to search public Actors.</p>}
          {actorSearchResults.length > 0 && <div className="grid gap-3 md:grid-cols-2">
            {actorSearchResults.map((actor) => <article key={actor.actorId} className="rounded-lg border border-ink-700 bg-ink-950 p-3 space-y-2">
              <div className="flex items-start justify-between gap-2">
                <div className="min-w-0"><h3 className="text-sm font-semibold">{actor.title}</h3><p className="text-xs text-mist-400">{actor.actorId}</p></div>
                {actor.verified && <span className="shrink-0 rounded-full bg-green-500/10 px-2 py-1 text-[10px] text-green-300">Apify verified</span>}
              </div>
              <p className="text-xs text-mist-300">{actor.description || actor.readmeSummary || "No description provided by the publisher."}</p>
              <div className="flex flex-wrap gap-x-3 gap-y-1 text-[11px] text-mist-400">
                <span>{actor.pricingModel.replace(/_/g, " ").toLowerCase()}</span>
                {actor.rating != null && <span>{actor.rating.toFixed(1)}/5 {actor.reviewCount != null ? `(${actor.reviewCount} reviews)` : "rating"}</span>}
                {actor.totalUsers != null && <span>{actor.totalUsers.toLocaleString()} users</span>}
                {actor.notice && actor.notice !== "NONE" && <span className="text-amber-300">{actor.notice.replace(/_/g, " ").toLowerCase()}</span>}
              </div>
              <div className="flex items-center justify-between gap-2">
                {actor.storeUrl && <a href={actor.storeUrl} target="_blank" rel="noreferrer" className="text-xs text-signal-300 underline">Review on Apify</a>}
                <button type="button" disabled={actor.notice === "UNDER_MAINTENANCE"}
                  onClick={() => { setActorId(actor.actorId); setActorInspection(null); setInputJson("{}"); if (!label.trim()) setLabel(`${actor.title} jobs`); inspectMutation.mutate(actor.actorId); }}
                  className="ml-auto rounded bg-signal-400 px-3 py-1.5 text-xs font-semibold text-ink-950 disabled:opacity-40">Select and inspect</button>
              </div>
            </article>)}
          </div>}
        </section>

        <section className="rounded-xl border border-ink-700 bg-ink-900 p-5 space-y-4">
          <div><h2 className="font-semibold">Add a job source</h2><p className="text-xs text-mist-300 mt-1">Connect a job-search Actor from Apify Store. You can paste its web address—JobOS will extract the Actor name. Start with the Actor’s default settings, preview the results, and only adjust advanced settings if the preview shows a mapping problem.</p></div>
          <div className="grid gap-3 sm:grid-cols-2">
            <label className="text-xs text-mist-300 space-y-1">Source label<input value={label} onChange={(e) => setLabel(e.target.value)} placeholder="India Java & React jobs" className="w-full rounded-lg border border-ink-700 bg-ink-950 px-3 py-2 text-sm text-mist-100" /></label>
            <label className="text-xs text-mist-300 space-y-1">Portal<select value={portal} onChange={(e) => { setPortal(e.target.value as DiscoverySource["portal"]); setAcknowledged(false); }} className="w-full rounded-lg border border-ink-700 bg-ink-950 px-3 py-2 text-sm text-mist-100">{PORTALS.map((p) => <option key={p.value} value={p.value}>{p.label}</option>)}</select></label>
            <label className="text-xs text-mist-300 space-y-1 sm:col-span-2">Apify Actor or Store URL<input value={actorId} onChange={(e) => { setActorId(e.target.value); setActorInspection(null); setInputJson("{}"); }} placeholder="Paste an Apify Store link" className="w-full rounded-lg border border-ink-700 bg-ink-950 px-3 py-2 text-sm text-mist-100" /><span className="block text-mist-400">Paste the Actor's Apify Store page link. JobOS checks the Actor and reads its published input form where available.</span></label>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <button type="button" onClick={() => inspectMutation.mutate(actorId)} disabled={!statusQuery.data?.connected || !actorId.trim() || inspectMutation.isPending} className="rounded border border-signal-400/40 px-4 py-2 text-sm text-signal-300 disabled:opacity-40">
              {inspectMutation.isPending ? "Checking Actor…" : "Inspect Actor and load its settings"}
            </button>
            {actorInspection && <span className="text-xs text-green-300">Verified: {actorInspection.title}{actorInspection.buildNumber ? ` · build ${actorInspection.buildNumber}` : ""}</span>}
          </div>
          {actorInspection && <div className="rounded-lg border border-ink-700 bg-ink-950 p-4 space-y-3">
            <div><p className="font-medium text-sm">{actorInspection.title}</p><p className="mt-1 text-xs text-mist-400">{actorInspection.description || "No Actor description published."}</p></div>
            {actorInspection.deprecated && <p role="alert" className="text-xs text-amber-300">This Actor is marked deprecated. Do not enable a schedule until you have reviewed the alternative.</p>}
            {actorInspection.schemaAvailable && actorInspection.inputSchema?.properties && <div className="grid gap-3 sm:grid-cols-2">
              {Object.entries(actorInspection.inputSchema.properties).map(([key, property]) => renderActorInputProperty(key, property))}
            </div>}
            {!actorInspection.schemaAvailable && <p className="text-xs text-mist-400">This Actor does not publish an input schema. Its example input has been loaded where available; use advanced JSON only if the Actor requires custom settings.</p>}
          </div>}
          <details className="rounded border border-ink-800 p-3">
            <summary className="cursor-pointer text-xs font-medium text-mist-200">Advanced actor input JSON (optional)</summary>
            <p className="mt-2 text-xs text-mist-400">Most Actors can use their example/default input. Edit JSON only for settings not shown above.</p>
            <textarea aria-label="Advanced actor input JSON" rows={5} value={inputJson} onChange={(e) => setInputJson(e.target.value)} className="mt-2 w-full rounded-lg border border-ink-700 bg-ink-950 px-3 py-2 font-mono text-xs text-mist-100" />
          </details>
          {selectedPortal.acknowledgement && <label className="flex items-start gap-2 text-xs text-mist-300"><input type="checkbox" checked={acknowledged} onChange={(e) => setAcknowledged(e.target.checked)} className="mt-0.5" /><span>I have reviewed the source platform's terms and understand that automated collection may be restricted. I am choosing to proceed using my own Apify account.</span></label>}
          {error && <p className="text-sm text-red-400">{error}</p>}
          <button onClick={() => createMutation.mutate()} disabled={!statusQuery.data?.connected || !label.trim() || !actorId.trim() || !!actorInspection?.deprecated || createMutation.isPending || (selectedPortal.acknowledgement && !acknowledged)} className="rounded-lg bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950 disabled:opacity-50">{createMutation.isPending ? "Saving…" : actorInspection?.deprecated ? "Choose a maintained Actor" : "Add source"}</button>
        </section>

        <section className="space-y-3">
          <h2 className="font-semibold">Your sources</h2>
          {sourcesQuery.isLoading && <p className="text-sm text-mist-300" role="status">Loading your job sources…</p>}
          {sourcesQuery.isError && <div role="alert" className="rounded-lg border border-red-500/30 bg-red-500/10 p-3 text-sm text-red-300">
            <p>{apiErrorMessage(sourcesQuery.error, "Could not load your job sources.")}</p>
            <button type="button" onClick={() => sourcesQuery.refetch()} className="mt-2 rounded border border-red-400/40 px-3 py-1.5 text-xs">Try again</button>
          </div>}
          {sourcesQuery.data?.length === 0 && <p className="text-sm text-mist-300">No sources yet.</p>}
          {sourcesQuery.data?.map((source) => {
            const active = runsQuery.data?.find((run) => run.sourceId === source.id && isDiscoveryRunActive(run));
            const mappingDraft = mappingDrafts[source.id] ?? JSON.stringify(source.fieldMapping ?? {}, null, 2);
            return <div key={source.id} className="rounded-xl border border-ink-700 bg-ink-900 p-4 space-y-3">
              <div className="flex flex-wrap items-start justify-between gap-3">
                <div><h3 className="font-semibold">{source.label}</h3><p className="text-xs text-mist-300">{source.portal} · {source.actorId} · max {source.maxItems} items · every {source.intervalMinutes} min</p><p className="mt-1 text-xs text-mist-300">Last status: {source.lastRunStatus ?? "Never run"} · {source.previewedAt ? "Preview verified" : "Preview required"}</p></div>
                <span className={`rounded-full border px-2 py-1 text-xs ${source.enabled ? "border-green-500/30 text-green-400" : "border-ink-700 text-mist-300"}`}>{source.enabled ? "Scheduled" : "Disabled"}</span>
              </div>
              <div className="flex flex-wrap gap-2">
                <button onClick={() => previewMutation.mutate(source.id)} disabled={!!active || previewMutation.isPending} className="rounded border border-ink-700 px-3 py-1.5 text-xs">Run preview</button>
                <button onClick={() => enableMutation.mutate({ sourceId: source.id, enabled: !source.enabled })} disabled={!source.previewedAt || !!active || enableMutation.isPending} className="rounded border border-ink-700 px-3 py-1.5 text-xs disabled:opacity-40">{source.enabled ? "Pause schedule" : "Enable schedule"}</button>
                <button onClick={() => runMutation.mutate(source.id)} disabled={!source.previewedAt || !!active || runMutation.isPending} className="rounded bg-signal-400 px-3 py-1.5 text-xs font-semibold text-ink-950 disabled:opacity-40">Import now</button>
                <button type="button" onClick={() => { if (window.confirm(`Delete the source “${source.label}”? Existing imported jobs will be kept.`)) deleteMutation.mutate(source.id); }} disabled={!!active || deleteMutation.isPending} className="rounded border border-red-500/40 px-3 py-1.5 text-xs text-red-300 disabled:opacity-40">Delete source</button>
                {active && <span className="text-xs text-yellow-400 self-center">{active.status}…</span>}
              </div>
              <details className="rounded border border-ink-800 p-3">
                <summary className="cursor-pointer text-xs font-medium text-mist-200">Advanced: adjust detected job fields</summary>
                <p className="mt-2 text-xs text-mist-400">Leave empty to auto-detect. Paths can select nested values, for example <code>company.name</code> or <code>description.full</code>.</p>
                <textarea aria-label={`Field mapping for ${source.label}`} rows={5} value={mappingDraft}
                  onChange={(e) => setMappingDrafts((drafts) => ({ ...drafts, [source.id]: e.target.value }))}
                  className="mt-2 w-full rounded border border-ink-700 bg-ink-950 px-3 py-2 font-mono text-xs text-mist-100" />
                <button onClick={() => saveMapping(source.id, source)} disabled={!!active || mappingMutation.isPending}
                  className="mt-2 rounded border border-ink-700 px-3 py-1.5 text-xs disabled:opacity-40">
                  {mappingMutation.isPending ? "Saving…" : "Save mapping"}
                </button>
              </details>
            </div>;
          })}
        </section>

        {runsQuery.isError && <div role="alert" className="rounded-lg border border-red-500/30 bg-red-500/10 p-3 text-sm text-red-300"><p>Recent discovery runs could not be loaded: {apiErrorMessage(runsQuery.error, "Check the backend connection and try again.")}</p><button type="button" onClick={() => runsQuery.refetch()} className="mt-2 rounded border border-red-400/40 px-3 py-1.5 text-xs">Try again</button></div>}
        {runsQuery.data && runsQuery.data.length > 0 && <section className="rounded-xl border border-ink-700 bg-ink-900 p-4">
          <h2 className="font-semibold mb-3">Recent discovery runs</h2>
          <div className="space-y-3">{runsQuery.data.map((run) => {
            const source = sourcesQuery.data?.find((item) => item.id === run.sourceId);
            return <div key={run.id} className="border-b border-ink-800 pb-3 text-xs">
              <div className="flex flex-wrap justify-between gap-2">
                <span>{source?.label ?? "Source"} · {run.preview ? "Preview" : "Import"} · {run.status}</span>
                <span>{run.itemsFetched} fetched · {run.itemsValid} mappable · {run.itemsSkipped} skipped
                  {!run.preview && ` · ${run.jobsCreated} new · ${run.jobsDuplicate} duplicates`}
                  {run.costUsd != null ? ` · $${run.costUsd.toFixed(4)}` : ""}
                </span>
              </div>
              {!run.preview && run.status === "SUCCEEDED" && <p className="mt-1 text-mist-300">
                ATS scoring: {run.scoringStatus.replace(/_/g, " ").toLowerCase()}
                {run.scoringStatus === "COMPLETED" ? ` · ${run.scoredJobs} job(s) scored` : ""}
              </p>}
              {run.scoringError && <p className="mt-1 text-amber-300">{run.scoringError}</p>}
              {run.error && <p className="mt-1 text-red-400">{run.error}</p>}
              {Object.keys(run.skipReasons ?? {}).length > 0 && <p className="mt-1 text-amber-300">
                Skip reasons: {Object.entries(run.skipReasons).map(([reason, count]) => `${reason.replace(/_/g, " ").toLowerCase()} (${count})`).join(", ")}
              </p>}
              {Object.keys(run.duplicateReasons ?? {}).length > 0 && <p className="mt-1 text-mist-300">
                Duplicate reasons: {Object.entries(run.duplicateReasons).map(([reason, count]) => `${reason.replace(/_/g, " ").toLowerCase()} (${count})`).join(", ")}
              </p>}
              {run.preview && run.previewItems && <details className="mt-2 rounded border border-ink-800 p-2">
                <summary className="cursor-pointer text-mist-200">Preview diagnostics · raw Actor output and mapping</summary>
                <div className="mt-2 space-y-2">
                  {run.fieldMappingSuggestions && Object.keys(run.fieldMappingSuggestions).length > 0 && <div>
                    <p className="font-medium text-signal-300">Suggested field mapping</p>
                    <ul className="mt-1 grid gap-1 sm:grid-cols-2">{Object.entries(run.fieldMappingSuggestions).map(([field, suggestion]) =>
                      <li key={field}><code>{field}</code> → <code>{suggestion.path}</code> <span className="text-mist-400">({suggestion.confidence}% confidence)</span></li>)}</ul>
                    {source && <button onClick={() => applySuggestedMapping(source.id, run)}
                      className="mt-2 rounded border border-signal-400/40 px-2 py-1 text-signal-300">Use suggestions in mapping editor</button>}
                  </div>}
                  {run.previewItems.map((item) => <details key={item.index} className="rounded bg-ink-950 p-2">
                    <summary className={item.skipReason ? "cursor-pointer text-amber-300" : "cursor-pointer text-green-300"}>
                      Item {item.index} · {item.skipReason ? `${item.skipReason}: ${item.skipMessage}` : "Mappable job"}
                    </summary>
                    {item.mapped && <><p className="mt-2 text-mist-300">Mapped job</p><pre className="mt-1 max-h-48 overflow-auto whitespace-pre-wrap break-words text-mist-200">{JSON.stringify(item.mapped, null, 2)}</pre></>}
                    <p className="mt-2 text-mist-300">Raw Actor output</p>
                    <pre className="mt-1 max-h-80 overflow-auto whitespace-pre-wrap break-words text-mist-200">{JSON.stringify(item.raw, null, 2)}</pre>
                  </details>)}
                </div>
              </details>}
            </div>;
          })}</div>
        </section>}
      </main>
    </div>
  );
}
