import { type FormEvent, useState } from "react";
import { useNavigate } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  fetchActiveMasterResume,
  fetchLatexTemplate,
  deleteLatexTemplate,
  fetchResumeUploadProgress,
  uploadMasterResume,
  uploadMasterResumeFile,
  uploadLatexTemplate,
  type ResumeResponse,
  type ResumeUploadStage,
} from "../api/resume";
import { apiErrorMessage } from "../api/errors";

export default function ResumeUpload() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [rawText, setRawText] = useState("");
  const [mode, setMode] = useState<"paste" | "file">("file");
  const [uploadId, setUploadId] = useState<string | null>(null);

  const { data: existing, isError: resumeLoadError, error: resumeLoadErrorDetail, refetch: refetchResume } = useQuery({
    queryKey: ["master-resume"],
    queryFn: fetchActiveMasterResume,
  });
  const latexTemplateQuery = useQuery({ queryKey: ["latex-template"], queryFn: fetchLatexTemplate });
  const latexUploadMutation = useMutation({
    mutationFn: uploadLatexTemplate,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["latex-template"] }),
  });
  const latexDeleteMutation = useMutation({
    mutationFn: deleteLatexTemplate,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["latex-template"] }),
  });

  const onResumeSaved = async (resume: ResumeResponse) => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ["master-resume"] }),
      queryClient.invalidateQueries({ queryKey: ["job-catalog"] }),
      queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
      queryClient.invalidateQueries({ queryKey: ["career-os-overview"] }),
    ]);
    if (resume.extractedJson?.extractionMode !== "RULE_BASED_PARTIAL") navigate("/jobs");
  };

  const uploadMutation = useMutation({
    mutationFn: ({ text, id }: { text: string; id: string }) => uploadMasterResume(text, id),
    onSuccess: async (resume) => {
      setUploadId(null);
      await onResumeSaved(resume);
    },
    onError: () => setUploadId(null),
  });

  const uploadFileMutation = useMutation({
    mutationFn: ({ file, id }: { file: File; id: string }) => uploadMasterResumeFile(file, id),
    onSuccess: async (resume) => {
      setUploadId(null);
      await onResumeSaved(resume);
    },
    onError: () => setUploadId(null),
  });

  const uploadPending = uploadMutation.isPending || uploadFileMutation.isPending;
  const uploadProgressQuery = useQuery({
    queryKey: ["resume-upload-progress", uploadId],
    queryFn: () => {
      if (!uploadId) throw new Error("No resume upload is in progress.");
      return fetchResumeUploadProgress(uploadId);
    },
    enabled: Boolean(uploadId && uploadPending),
    refetchInterval: uploadPending ? 1000 : false,
    retry: 2,
  });

  function progressMessage(stage: ResumeUploadStage | undefined): string {
    switch (stage) {
      case "EXTRACTING_TEXT":
        return "Reading resume text…";
      case "ANALYZING":
        return "Trying your configured AI providers…";
      case "LOCAL_AI":
        return "Analyzing with local AI. This may take a little longer…";
      case "LOCAL_FALLBACK":
        return "Cloud AI is unavailable; switched to local AI. This can take a few minutes—keep this page open.";
      case "PARTIAL_EXTRACTION":
        return "AI extraction was unavailable; saving explicitly listed skills only…";
      case "GENERATING_EMBEDDING":
        return "Extraction is complete; preparing resume matching…";
      case "COMPLETE":
        return "Extraction complete; finishing the upload…";
      default:
        return "Extracting text and analyzing with your configured AI routing…";
    }
  }

  const currentProgressMessage = progressMessage(uploadProgressQuery.data?.stage);

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    const id = crypto.randomUUID();
    setUploadId(id);
    uploadMutation.mutate({ text: rawText, id });
  }

  function handleFileChange(e: React.ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0];
    if (file) {
      const id = crypto.randomUUID();
      setUploadId(id);
      uploadFileMutation.mutate({ file, id });
    }
  }

  function extractErrorMessage(error: unknown): string {
    return apiErrorMessage(error, "The resume could not be uploaded. Check the file type and size, then try again.");
  }

  return (
    <div className="min-h-screen bg-ink-950 text-mist-100">

      <main className="px-8 py-12 max-w-2xl mx-auto">
        <h1 className="font-display text-2xl font-semibold mb-2">Master resume</h1>
        <p className="text-mist-300 text-sm mb-8">
          Upload your resume as a PDF, DOCX, or plain text file — or paste the text directly.
          The AI extracts your skills, experience, and education once; every job gets scored
          against this automatically.
        </p>

        {resumeLoadError && <div className="mb-6 rounded-lg border border-red-500/30 bg-red-500/5 p-3 text-sm" role="alert"><p>{apiErrorMessage(resumeLoadErrorDetail, "Your current master resume could not be loaded.")}</p><button type="button" onClick={() => refetchResume()} className="mt-2 text-signal-400 underline">Retry</button></div>}
        {existing && (
          <div className="mb-6 rounded-lg border border-ink-700 bg-ink-900 p-4">
            <p className="text-sm text-mist-300 mb-2">Current master resume (v{existing.version}) · {existing.extractedJson?.skills?.length ?? 0} extracted skills:</p>
            {existing.extractedJson?.extractionMode === "RULE_BASED_PARTIAL" && (
              <p role="status" className="mb-3 rounded-lg border border-amber-400/40 bg-amber-400/5 p-3 text-sm text-amber-300">
                Resume saved using explicit skills only because AI extraction was unavailable. Other fields may be incomplete.
                Configure a working AI provider in Settings and upload again for full extraction.
              </p>
            )}
            <div className="flex flex-wrap gap-1.5">
              {(existing.extractedJson?.skills ?? []).map((skill) => (
                <span
                  key={skill}
                  className="rounded-full bg-ink-800 border border-ink-700 px-2.5 py-0.5 text-xs text-mist-100"
                >
                  {skill}
                </span>
              ))}
            </div>
          </div>
        )}

        <section className="mb-8 rounded-lg border border-ink-700 bg-ink-900 p-4" aria-label="Custom LaTeX template">
          <h2 className="text-sm font-semibold text-mist-100">Custom LaTeX template</h2>
          <p className="mt-1 text-xs leading-5 text-mist-300">Optional .tex layout for future tailored resumes. It must include: FULL_NAME, CONTACT_LINE, SUMMARY, SKILLS, EXPERIENCE, and EDUCATION placeholders. Compilation runs without shell escape and resume text is always escaped.</p>
          <div className="mt-3 flex flex-wrap items-center gap-3">
            <label className="cursor-pointer rounded-lg border border-signal-400/40 px-3 py-2 text-xs font-semibold text-signal-300">
              {latexUploadMutation.isPending ? "Uploading…" : "Upload .tex template"}
              <input type="file" accept=".tex,text/x-tex" className="hidden" disabled={latexUploadMutation.isPending} onChange={(event) => {
                const file = event.target.files?.[0];
                if (file) latexUploadMutation.mutate(file);
                event.currentTarget.value = "";
              }} />
            </label>
            {latexTemplateQuery.data && <><span className="text-xs text-green-300">Using {latexTemplateQuery.data.originalFilename}</span><button type="button" onClick={() => latexDeleteMutation.mutate()} disabled={latexDeleteMutation.isPending} className="text-xs text-red-300 underline disabled:opacity-50">Remove template</button></>}
          </div>
          {latexUploadMutation.isError && <p className="mt-2 text-xs text-red-400" role="alert">{apiErrorMessage(latexUploadMutation.error, "The template could not be saved.")}</p>}
        </section>

        <div className="flex gap-2 mb-6">
          <button
            onClick={() => setMode("file")}
            className={`rounded-lg px-3 py-1.5 text-xs font-medium ${
              mode === "file" ? "bg-signal-400 text-ink-950" : "border border-ink-700 text-mist-300"
            }`}
          >
            Upload file
          </button>
          <button
            onClick={() => setMode("paste")}
            className={`rounded-lg px-3 py-1.5 text-xs font-medium ${
              mode === "paste" ? "bg-signal-400 text-ink-950" : "border border-ink-700 text-mist-300"
            }`}
          >
            Paste text
          </button>
        </div>

        {uploadPending && (
          <p className="mb-4 text-sm text-mist-300" role="status" aria-live="polite">
            {currentProgressMessage}
          </p>
        )}

        {mode === "file" ? (
          <div className="space-y-4">
            <label className="flex flex-col items-center justify-center rounded-lg border-2 border-dashed border-ink-700 bg-ink-900 px-4 py-10 cursor-pointer hover:border-signal-400/50">
              <span className="text-sm text-mist-300 mb-1">Drop your resume here or click to browse</span>
              <span className="text-xs text-mist-300/70">PDF, DOCX, or TXT — max 10MB</span>
              <input
                type="file"
                accept=".pdf,.docx,.txt"
                disabled={uploadFileMutation.isPending}
                onChange={handleFileChange}
                className="hidden"
              />
            </label>

            {uploadFileMutation.isError && (
              <p className="text-sm text-red-500" role="alert">
                {extractErrorMessage(uploadFileMutation.error)}
              </p>
            )}
          </div>
        ) : (
          <form onSubmit={handleSubmit} className="space-y-4">
            <textarea
              required
              minLength={50}
              value={rawText}
              onChange={(e) => setRawText(e.target.value)}
              rows={16}
              placeholder="Paste your full resume text here…"
              className="w-full rounded-lg border border-ink-700 bg-ink-900 px-4 py-3 text-sm text-mist-100 placeholder:text-mist-300/50 focus:outline-none focus:ring-2 focus:ring-signal-400 font-mono"
            />

            {uploadMutation.isError && (
              <p className="text-sm text-red-500" role="alert">
                {extractErrorMessage(uploadMutation.error)}
              </p>
            )}

            <button
              type="submit"
              disabled={uploadMutation.isPending}
              className="rounded-lg bg-signal-400 px-5 py-2.5 text-sm font-semibold text-ink-950 hover:bg-signal-500 transition-colors disabled:opacity-60"
            >
              {uploadMutation.isPending ? "Extracting…" : "Save & extract"}
            </button>
          </form>
        )}
      </main>
    </div>
  );
}
