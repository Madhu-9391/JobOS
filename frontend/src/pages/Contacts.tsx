import { type FormEvent, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { addContact, updateContact, archiveContact, fetchContacts, discoverContacts, type Contact } from "../api/referrals";
import { apiErrorMessage } from "../api/errors";

export default function Contacts() {
  const queryClient = useQueryClient();
  const [contactCompany, setContactCompany] = useState("");
  const [discoveryCompany, setDiscoveryCompany] = useState("");
  const [name, setName] = useState("");
  const [role, setRole] = useState("");
  const [email, setEmail] = useState("");
  const [linkedinUrl, setLinkedinUrl] = useState("");
  const [discoveryDomain, setDiscoveryDomain] = useState("");
  const [editingContactId, setEditingContactId] = useState<string | null>(null);
  const [companyFilter, setCompanyFilter] = useState("");
  const [companySearch, setCompanySearch] = useState("");
  const [formNotice, setFormNotice] = useState<string | null>(null);

  const {
    data: contacts,
    isLoading: contactsLoading,
    isError: contactsError,
    error: contactsErrorDetail,
    refetch: refetchContacts,
  } = useQuery({ queryKey: ["contacts", companyFilter], queryFn: () => fetchContacts(companyFilter.trim() || undefined) });

  const discoveryMutation = useMutation({
    mutationFn: () => discoverContacts({ company: discoveryCompany, domain: discoveryDomain }),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["contacts"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
      ]);
    },
  });

  const addMutation = useMutation({
    mutationFn: addContact,
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["contacts"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
      ]);
      setContactCompany(""); setName(""); setRole(""); setEmail(""); setLinkedinUrl("");
      setFormNotice("Contact added.");
    },
  });

  const editMutation = useMutation({
    mutationFn: () => updateContact(editingContactId!, {
      company: contactCompany, name, role: role || undefined, email: email || undefined,
      linkedinUrl: linkedinUrl || undefined,
    }),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["contacts"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
      ]);
      resetContactForm(false);
      setFormNotice("Contact updated.");
    },
  });

  const archiveMutation = useMutation({
    mutationFn: archiveContact,
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["contacts"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
      ]);
      if (editingContactId) resetContactForm(false);
      setFormNotice("Contact archived. Existing referral history has been preserved.");
    },
  });

  function resetContactForm(clearNotice = true) {
    setEditingContactId(null);
    setContactCompany(""); setName(""); setRole(""); setEmail(""); setLinkedinUrl("");
    addMutation.reset(); editMutation.reset();
    if (clearNotice) setFormNotice(null);
  }

  function startEditing(contact: Contact) {
    setEditingContactId(contact.id);
    setContactCompany(contact.company);
    setName(contact.name);
    setRole(contact.role ?? "");
    setEmail(contact.email ?? "");
    setLinkedinUrl(contact.linkedinUrl ?? "");
    addMutation.reset(); editMutation.reset();
    setFormNotice(null);
    window.scrollTo({ top: 0, behavior: "smooth" });
  }

  function handleArchive(contact: Contact) {
    const confirmed = window.confirm(`Archive ${contact.name} at ${contact.company}? Existing referral history will be preserved.`);
    if (confirmed) archiveMutation.mutate(contact.id);
  }

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (editingContactId) editMutation.mutate();
    else addMutation.mutate({ company: contactCompany, name, role: role || undefined, email: email || undefined, linkedinUrl: linkedinUrl || undefined });
  }

  return (
    <div className="min-h-screen bg-ink-950 text-mist-100">
      <main className="px-8 py-10 max-w-2xl mx-auto">
        <h1 className="font-display text-2xl font-semibold mb-2">Contacts</h1>
        <p className="text-mist-300 text-sm mb-6">
          Discover publicly listed employee work emails through the optional Hunter domain-search integration, or add a contact manually. JobOS never guesses employee email formats. Provider verification status and source are shown per contact.
        </p>

        <section className="rounded-lg border border-ink-700 bg-ink-900 p-4 mb-5 space-y-3">
          <h2 className="text-sm font-semibold">Discover employees at a company</h2>
          <p className="text-xs text-mist-300">Requires HUNTER_API_KEY in your local .env. This is an optional third-party API and may have usage limits or charges. Only verified work addresses are eligible for automatic referral sending.</p>
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <input aria-label="Company name" value={discoveryCompany} onChange={(e) => setDiscoveryCompany(e.target.value)} placeholder="Company name" className="rounded border border-ink-700 bg-ink-800 px-3 py-2 text-sm" />
            <input aria-label="Company domain" value={discoveryDomain} onChange={(e) => setDiscoveryDomain(e.target.value)} placeholder="Company domain (example.com)" className="rounded border border-ink-700 bg-ink-800 px-3 py-2 text-sm" />
          </div>
          <button type="button" onClick={() => discoveryMutation.mutate()} disabled={!discoveryCompany.trim() || !discoveryDomain.trim() || discoveryMutation.isPending} className="rounded-lg bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950 disabled:opacity-50">
            {discoveryMutation.isPending ? "Searching…" : "Find employee emails"}
          </button>
          {discoveryMutation.isError && <p className="text-xs text-red-400" role="alert">{apiErrorMessage(discoveryMutation.error, "Contact discovery failed. Check your Hunter API key, domain and provider quota.")}</p>}
          {discoveryMutation.isSuccess && <p className="text-xs text-green-400">Found and saved {discoveryMutation.data.length} contact(s).</p>}
        </section>

        <form onSubmit={handleSubmit} className="rounded-lg border border-ink-700 bg-ink-900 p-4 mb-8 grid grid-cols-1 sm:grid-cols-2 gap-3">
          <h2 className="sm:col-span-2 text-sm font-semibold">{editingContactId ? "Edit contact" : "Add a contact"}</h2>
          <input aria-label="Company" required value={contactCompany} onChange={(e) => setContactCompany(e.target.value)} placeholder="Company"
            className="rounded border border-ink-700 bg-ink-800 px-3 py-2 text-sm col-span-1" />
          <input aria-label="Name" required value={name} onChange={(e) => setName(e.target.value)} placeholder="Name"
            className="rounded border border-ink-700 bg-ink-800 px-3 py-2 text-sm col-span-1" />
          <input aria-label="Role" value={role} onChange={(e) => setRole(e.target.value)} placeholder="Role (optional)"
            className="rounded border border-ink-700 bg-ink-800 px-3 py-2 text-sm col-span-1" />
          <input aria-label="Email" value={email} onChange={(e) => setEmail(e.target.value)} placeholder="Email (optional)" type="email"
            className="rounded border border-ink-700 bg-ink-800 px-3 py-2 text-sm col-span-1" />
          <input aria-label="LinkedIn URL" value={linkedinUrl} onChange={(e) => setLinkedinUrl(e.target.value)} placeholder="LinkedIn URL (optional)"
            className="rounded border border-ink-700 bg-ink-800 px-3 py-2 text-sm sm:col-span-2" />
          <button type="submit" disabled={addMutation.isPending || editMutation.isPending}
            className="sm:col-span-2 rounded-lg bg-signal-400 py-2 text-sm font-semibold text-ink-950 hover:bg-signal-500 disabled:opacity-60">
            {addMutation.isPending || editMutation.isPending ? "Saving…" : editingContactId ? "Save changes" : "Add contact"}
          </button>
          {editingContactId && <button type="button" onClick={() => resetContactForm()} className="sm:col-span-2 rounded-lg border border-ink-700 py-2 text-sm text-mist-300">Cancel editing</button>}
          {(addMutation.isError || editMutation.isError) && <p className="sm:col-span-2 text-xs text-red-400" role="alert">{apiErrorMessage(addMutation.error ?? editMutation.error, "Could not save this contact. Check the details and try again.")}</p>}
          {formNotice && <p className="sm:col-span-2 text-xs text-green-400" role="status">{formNotice}</p>}
          {archiveMutation.isError && <p className="sm:col-span-2 text-xs text-red-400" role="alert">{apiErrorMessage(archiveMutation.error, "Contact could not be archived.")}</p>}
        </form>

        <form onSubmit={(event) => { event.preventDefault(); setCompanyFilter(companySearch.trim()); }} className="mb-3 flex gap-2">
          <label className="sr-only" htmlFor="contacts-company-filter">Filter contacts by company</label>
          <input id="contacts-company-filter" value={companySearch} onChange={(e) => setCompanySearch(e.target.value)} placeholder="Filter by company" className="min-w-0 flex-1 rounded-lg border border-ink-700 bg-ink-900 px-3 py-2 text-sm" />
          <button type="submit" className="rounded-lg border border-ink-700 px-3 py-2 text-sm">Search</button>
          {companyFilter && <button type="button" onClick={() => { setCompanyFilter(""); setCompanySearch(""); }} className="rounded-lg border border-ink-700 px-3 py-2 text-sm text-mist-300">Clear</button>}
        </form>
        <div className="space-y-2">
          {contactsLoading && <p className="text-sm text-mist-300">Loading contacts…</p>}
          {contactsError && <div className="rounded-lg border border-red-500/30 bg-red-500/5 p-3 text-sm" role="alert"><p>{apiErrorMessage(contactsErrorDetail, "Contacts could not be loaded.")}</p><button type="button" onClick={() => refetchContacts()} className="mt-2 text-signal-400 underline">Retry</button></div>}
          {!contactsLoading && !contactsError && contacts?.length === 0 && <p className="text-sm text-mist-300">{companyFilter ? "No contacts match this company. Clear the filter to see all contacts." : "No contacts yet. Add one manually or discover verified work contacts above."}</p>}
          {contacts?.map((c) => (
            <div key={c.id} className="rounded-lg border border-ink-700 bg-ink-900 p-3 flex justify-between items-center">
              <div>
                <p className="text-sm font-medium">{c.name} {c.role ? `· ${c.role}` : ""}</p>
                <p className="text-xs text-mist-300">{c.company}{c.email ? ` · ${c.email}` : " · no email yet"}</p>
                <p className="text-[11px] text-mist-400">{c.source}{c.emailVerified ? " · provider-verified" : c.email ? " · not verified" : ""}</p>
              </div>
              <div className="ml-3 flex flex-col items-end gap-2">
                <span className={`text-xs font-mono ${c.emailVerified ? "text-green-400" : "text-mist-300"}`}>{Math.round(c.confidenceScore * 100)}% confidence</span>
                <div className="flex gap-2">
                  <button type="button" onClick={() => startEditing(c)} className="text-xs text-signal-400 hover:underline">Edit</button>
                  <button type="button" onClick={() => handleArchive(c)} disabled={archiveMutation.isPending} className="text-xs text-red-400 hover:underline disabled:opacity-50">Archive</button>
                </div>
              </div>
            </div>
          ))}
        </div>
      </main>
    </div>
  );
}
