import { FormEvent, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { apiClient } from "../api/client";
import { apiErrorMessage } from "../api/errors";

interface CompanyWatch {
  id: string;
  company: string;
  careerUrl: string;
  boardUrl: string | null;
  provider: string | null;
  intervalMinutes: number;
  enabled: boolean;
  claimedAt: string | null;
  lastVerifiedAt: string | null;
  lastError: string | null;
}

const key = ["company-watches"] as const;
const fields = "w-full rounded border border-ink-700 bg-ink-950 px-3 py-2 text-sm";
const button = "rounded border border-ink-700 px-3 py-2 text-sm hover:border-signal-400 disabled:opacity-50";
const intervals = [[60, "Hourly"], [360, "Every 6 hours"], [1440, "Daily"], [10080, "Weekly"]] as const;

export default function CompanyWatches() {
  const client = useQueryClient();
  const [company, setCompany] = useState("");
  const [careerUrl, setCareerUrl] = useState("");
  const [boardUrl, setBoardUrl] = useState("");
  const [intervalMinutes, setIntervalMinutes] = useState(1440);
  const [notice, setNotice] = useState("");
  const query = useQuery({
    queryKey: key,
    queryFn: async () => (await apiClient.get<CompanyWatch[]>("/api/company-watches")).data,
    refetchInterval: 15000,
  });
  const refreshLists = () => {
    void client.invalidateQueries({ queryKey: key });
    void client.invalidateQueries({ queryKey: ["job-catalog"] });
  };
  const add = useMutation({
    mutationFn: () => apiClient.post("/api/company-watches", { company, careerUrl, boardUrl, intervalMinutes }),
    onSuccess: () => {
      setCompany("");
      setCareerUrl("");
      setBoardUrl("");
      setNotice("Company followed.");
      refreshLists();
    },
    onError: error => setNotice(apiErrorMessage(error, "Could not follow this company.")),
  });
  const update = useMutation({
    mutationFn: ({ watch, changes }: { watch: CompanyWatch; changes: Partial<CompanyWatch> }) =>
      apiClient.patch(`/api/company-watches/${watch.id}`, {
        enabled: watch.enabled, intervalMinutes: watch.intervalMinutes, ...changes,
      }),
    onSuccess: () => { setNotice(""); refreshLists(); },
    onError: error => setNotice(apiErrorMessage(error, "Could not update the watch.")),
  });
  const refresh = useMutation({
    mutationFn: (id: string) => apiClient.post(`/api/company-watches/${id}/refresh`),
    onSuccess: () => { setNotice("Refresh queued."); refreshLists(); },
    onError: error => setNotice(apiErrorMessage(error, "Could not queue a refresh.")),
  });

  function follow(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    add.mutate();
  }

  return (
    <section className="space-y-4 rounded-xl border border-ink-700 bg-ink-900 p-5">
      <h2 className="font-semibold">Company watchlist</h2>
      <p className="text-xs text-mist-300">Follow a company careers page. JobOS checks supported Greenhouse, Lever, and Ashby boards on your schedule.</p>
      <form onSubmit={follow} className="grid gap-3 sm:grid-cols-2">
        <label className="space-y-1 text-xs">Company name
          <input required maxLength={160} className={fields} value={company} onChange={e => setCompany(e.target.value)} />
        </label>
        <label className="space-y-1 text-xs">Careers page URL
          <input type="url" required maxLength={1000} className={fields} value={careerUrl} onChange={e => setCareerUrl(e.target.value)} />
        </label>
        <label className="space-y-1 text-xs">ATS board URL if different
          <input type="url" maxLength={1000} className={fields} value={boardUrl} onChange={e => setBoardUrl(e.target.value)} />
        </label>
        <label className="space-y-1 text-xs">Check frequency
          <select className={fields} value={intervalMinutes} onChange={e => setIntervalMinutes(Number(e.target.value))}>
            {intervals.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select>
        </label>
        <button type="submit" className={`${button} justify-self-start`} disabled={add.isPending}>Follow company</button>
      </form>
      {notice && <p role="status" className="text-sm text-mist-300">{notice}</p>}
      {query.isLoading && <p className="text-sm">Loading followed companies…</p>}
      {query.isError && <p role="alert" className="text-sm">{apiErrorMessage(query.error, "Could not load the watchlist.")}</p>}
      {query.data?.map(watch => (
        <article key={watch.id} className="space-y-2 rounded border border-ink-700 p-3">
          <h3 className="font-medium"><a href={watch.careerUrl} target="_blank" rel="noreferrer">{watch.company}</a></h3>
          <p className="text-xs text-mist-300">
            {watch.provider ?? "Needs a supported board URL"}
            {!watch.enabled ? " · Paused" : watch.claimedAt ? " · Checking" : ""}
            {watch.lastVerifiedAt && ` · Last verified ${new Date(watch.lastVerifiedAt).toLocaleString()}`}
          </p>
          {watch.lastError && <p className="text-sm text-amber-300">{watch.lastError}</p>}
          <div className="flex flex-wrap gap-2">
            <select aria-label={`Check frequency for ${watch.company}`} className={button} value={watch.intervalMinutes}
              disabled={update.isPending} onChange={event => update.mutate({ watch, changes: { intervalMinutes: Number(event.target.value) } })}>
              {intervals.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
            </select>
            <button type="button" className={button} disabled={update.isPending}
              onClick={() => update.mutate({ watch, changes: { enabled: !watch.enabled } })}>{watch.enabled ? "Pause" : "Resume"}</button>
            <button type="button" className={button} disabled={!watch.enabled || !watch.provider || Boolean(watch.claimedAt) || refresh.isPending}
              onClick={() => refresh.mutate(watch.id)}>Refresh board</button>
          </div>
          {!watch.provider && <form className="flex flex-wrap gap-2" onSubmit={event => {
            event.preventDefault();
            const url = String(new FormData(event.currentTarget).get("boardUrl"));
            update.mutate({ watch, changes: { boardUrl: url } });
          }}>
            <input required name="boardUrl" type="url" maxLength={1000} aria-label={`ATS board URL for ${watch.company}`} className={`${fields} flex-1`} />
            <button className={button} disabled={update.isPending}>Connect board</button>
          </form>}
        </article>
      ))}
    </section>
  );
}
