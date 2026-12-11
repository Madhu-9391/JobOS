export function classifyDocumentField(label: string): "resume" | "coverLetter" | undefined {
  const normalized = label.replace(/([a-z])([A-Z])/g, "$1 $2").replace(/[_-]/g, " ");
  const cover = /cover\s*letter/i.test(normalized);
  const resume = /resume|résumé|curriculum vitae|\bcv\b/i.test(normalized);
  if (cover && resume) return undefined; // ambiguous input must be reviewed
  return cover ? "coverLetter" : resume ? "resume" : undefined;
}
