import { useState, type FormEvent } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "react-router-dom";
import { importLinkedInJob } from "../api/linkedinJobs";
import { fetchTargetTitles } from "../api/discovery";
import { apiErrorMessage } from "../api/errors";

const inputStyle = "mt-1 block w-full rounded border border-ink-700 bg-ink-950 px-3 py-2 text-sm";

export default function LinkedInJobImport() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [title, setTitle] = useState("");
  const [company, setCompany] = useState("");
  const [applyUrl, setApplyUrl] = useState("");
  const [description, setDescription] = useState("");
  const roles = useQuery({ queryKey: ["target-titles"], queryFn: fetchTargetTitles });
  const save = useMutation({
    mutationFn: () => importLinkedInJob({ title, company, applyUrl, description }),
    onSuccess: job => {
      void queryClient.invalidateQueries({ queryKey: ["job-catalog"] });
      navigate(`/tailor/${job.jobId}`);
    },
  });

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    save.mutate();
  }

  return (
    <details className="mb-6 rounded-xl border border-ink-700 bg-ink-900 p-4">
      <summary className="cursor-pointer font-semibold">Import a LinkedIn job</summary>
      <p className="mt-3 text-sm text-mist-300">Paste the posting link and job description to score and tailor it in JobOS.</p>
      <div className="mt-2 flex flex-wrap gap-3 text-xs">
        <a href="https://www.linkedin.com/jobs/search/" target="_blank" rel="noreferrer" className="text-signal-400 underline">Search LinkedIn Jobs</a>
        {roles.data?.slice(0, 5).map(role => <a key={role}
          href={`https://www.linkedin.com/jobs/search/?keywords=${encodeURIComponent(role)}`}
          target="_blank" rel="noreferrer" className="text-signal-400 underline">{role}</a>)}
      </div>
      <form onSubmit={submit} className="mt-4 grid gap-3 sm:grid-cols-2">
        <label className="text-sm sm:col-span-2">LinkedIn posting URL
          <input type="url" value={applyUrl} onChange={e => setApplyUrl(e.target.value)} required maxLength={1000} className={inputStyle} />
        </label>
        <label className="text-sm">Job title
          <input value={title} onChange={e => setTitle(e.target.value)} required maxLength={500} className={inputStyle} />
        </label>
        <label className="text-sm">Employer
          <input value={company} onChange={e => setCompany(e.target.value)} required maxLength={255} className={inputStyle} />
        </label>
        <label className="text-sm sm:col-span-2">Job description
          <textarea value={description} onChange={e => setDescription(e.target.value)} required maxLength={75000} rows={4} className={inputStyle} />
        </label>
        <button type="submit" disabled={save.isPending || !title.trim() || !company.trim() || !description.trim()}
          className="justify-self-start rounded bg-signal-400 px-3 py-2 text-sm font-semibold text-ink-950 disabled:opacity-50">
          {save.isPending ? "Saving..." : "Save LinkedIn job"}
        </button>
        {save.isError && <p role="alert" className="text-sm text-red-300 sm:col-span-2">{apiErrorMessage(save.error, "Could not save the LinkedIn posting.")}</p>}
      </form>
    </details>
  );
}
