import { useRef, useState, type FormEvent } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
  updateVendorProfile,
  uploadVendorDocument,
  vendorKeys,
  type DocumentType,
  type VendorProfile as Profile,
} from '../../api/vendor';
import { ApiError } from '../../api/client';
import { ErrorAlert, errorText } from '../../components/ErrorAlert';
import { formatLocal } from '../../components/formatDate';
import { isActivelyQualified, STATUS_LABELS, useVendorProfile } from './common';
import { ProfileFields } from './ProfileFields';
import {
  formFromProfile,
  toProfileUpdate,
  validateForm,
  type FormErrors,
  type ProfileFormState,
} from './profileForm';

const EDITABLE = ['REGISTERED', 'DOCS_SUBMITTED', 'REJECTED'];
const MAX_BYTES = 10 * 1024 * 1024;
const ALLOWED_EXT = ['pdf', 'png', 'jpg', 'jpeg'];
const ALLOWED_MIME = ['application/pdf', 'image/png', 'image/jpeg'];
const DOC_LABELS: Record<DocumentType, string> = { NDA: 'NDA', CREDIT_CHECK: 'Credit check', OTHER: 'Other' };

const startsWith = (b: Uint8Array, sig: number[]) => b.length >= sig.length && sig.every((v, i) => b[i] === v);

function readHead(file: File): Promise<ArrayBuffer> {
  const part = file.slice(0, 8);
  if (typeof part.arrayBuffer === 'function') return part.arrayBuffer();
  return new Promise((resolve, reject) => {
    // fallback for environments without Blob.arrayBuffer (e.g. jsdom)
    const reader = new FileReader();
    reader.onload = () => resolve(reader.result as ArrayBuffer);
    reader.onerror = () => reject(reader.error);
    reader.readAsArrayBuffer(part);
  });
}

async function sniff(file: File): Promise<string | null> {
  try {
    const head = new Uint8Array(await readHead(file));
    if (startsWith(head, [0x25, 0x50, 0x44, 0x46, 0x2d])) return 'application/pdf'; // %PDF-
    if (startsWith(head, [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])) return 'image/png';
    if (startsWith(head, [0xff, 0xd8, 0xff])) return 'image/jpeg';
  } catch {
    /* unreadable */
  }
  return null;
}

const REJECTED = 'The file was rejected: it must be a genuine PDF, PNG or JPG.';

/** Mirrors the backend's DocumentValidator (extension, declared type, size, magic bytes); returns an error or null. */
export async function checkFile(file: File): Promise<string | null> {
  const ext = file.name.includes('.') ? file.name.split('.').pop()!.toLowerCase() : '';
  if (!ALLOWED_EXT.includes(ext)) return 'Only PDF, PNG or JPG files are accepted.';
  if (!ALLOWED_MIME.includes(file.type)) return REJECTED; // an empty or unknown type fails too
  if (file.size === 0) return 'The file is empty.';
  if (file.size > MAX_BYTES) return 'The file is larger than 10 MB.';
  const real = await sniff(file);
  if (real === null || real !== file.type) return REJECTED;
  return null;
}

/** User-facing text for a failed upload request. */
function uploadErrorText(e: unknown): string {
  if (e instanceof ApiError) {
    if (e.status === 413) return 'The file is larger than 10 MB.';
    if (e.status === 400) return e.curated && e.message ? e.message : REJECTED;
  }
  return errorText(e);
}

function Summary({ p }: { p: Profile }) {
  return (
    <section className="panel panel-accent" aria-label="Company summary">
      <h2>Company</h2>
      <p>
        Status: <span className={`badge${p.status === 'DOCS_SUBMITTED' ? ' badge-pending' : ''}`}>{STATUS_LABELS[p.status]}</span>
      </p>
      {p.status === 'REJECTED' && p.decisionNote && (
        <p className="banner">Legal&apos;s note: {p.decisionNote}</p>
      )}
      <dl>
        <dt>Legal business name</dt>
        <dd>{p.legalName}</dd>
        <dt>Tax ID</dt>
        <dd>{p.taxIdLast4 ? `•••• ${p.taxIdLast4}` : '—'}</dd>
        <dt>Login email</dt>
        <dd>{p.contactEmail}</dd>
      </dl>
    </section>
  );
}

function ProfileEdit({ p }: { p: Profile }) {
  const qc = useQueryClient();
  const editable = EDITABLE.includes(p.status);
  const [form, setForm] = useState<ProfileFormState>(() => formFromProfile(p));
  const [errors, setErrors] = useState<FormErrors>({});
  const [saved, setSaved] = useState(false);
  const save = useMutation({
    mutationFn: updateVendorProfile,
    onSuccess: (updated) => {
      qc.setQueryData(vendorKeys.profile, updated);
      setSaved(true);
    },
  });
  const submit = (e: FormEvent) => {
    e.preventDefault();
    setSaved(false);
    const found = validateForm(form, { registration: false });
    setErrors(found);
    if (Object.keys(found).length === 0) save.mutate(toProfileUpdate(form));
  };
  return (
    <form onSubmit={submit} noValidate aria-label="Company profile" className="panel">
      <h2>Edit profile</h2>
      {!editable && (
        <p className="banner">
          Your profile can no longer be edited while your status is {STATUS_LABELS[p.status]}. Contact Legal if
          something needs to change.
        </p>
      )}
      <ProfileFields value={form} onChange={setForm} errors={errors} registration={false} disabled={!editable} />
      <ErrorAlert error={save.error} />
      {saved && <p role="status">Profile saved.</p>}
      {editable && (
        <button type="submit" disabled={save.isPending}>
          Save profile
        </button>
      )}
    </form>
  );
}

const LOCKED_MESSAGE =
  'Your qualification is active; upload new documents after it expires or when Legal asks you to.';

function Documents({ p }: { p: Profile }) {
  const qc = useQueryClient();
  const locked = isActivelyQualified(p); // NDA / credit check are what Legal reviewed: no silent replacement
  const [type, setType] = useState<DocumentType>(locked ? 'OTHER' : 'NDA');
  const [file, setFile] = useState<File | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const input = useRef<HTMLInputElement>(null);
  const upload = useMutation({
    mutationFn: ({ t, f }: { t: DocumentType; f: File }) => uploadVendorDocument(t, f),
    onMutate: () => setProblem(null),
    onSuccess: () => {
      setFile(null);
      if (input.current) input.current.value = '';
      void qc.invalidateQueries({ queryKey: vendorKeys.profile });
    },
  });
  // after an expiry only documents uploaded AFTER it count (the same rule the server applies)
  const since = p.status === 'EXPIRED' && p.expiredAt ? new Date(p.expiredAt).getTime() : null;
  const has = (t: DocumentType) =>
    p.documents.some((d) => d.docType === t && d.current && (since === null || new Date(d.uploadedAt).getTime() > since));
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (locked && type !== 'OTHER') return setProblem(LOCKED_MESSAGE);
    const msg = file ? await checkFile(file) : 'Choose a file to upload.';
    setProblem(msg);
    if (!msg && file) upload.mutate({ t: type, f: file });
  };
  return (
    <section className="panel" aria-label="Documents">
      <h2>Documents</h2>
      <ul>
        <li>NDA: {has('NDA') ? '✓ uploaded' : 'missing'}</li>
        <li>Credit check: {has('CREDIT_CHECK') ? '✓ uploaded' : 'missing'}</li>
      </ul>
      {locked && <p className="banner">{LOCKED_MESSAGE}</p>}
      <form onSubmit={(e) => void submit(e)} noValidate>
        <div className="field">
          <label htmlFor="doc-type">Document type</label>
          <select id="doc-type" value={type} onChange={(e) => setType(e.target.value as DocumentType)}>
            {(Object.keys(DOC_LABELS) as DocumentType[]).map((t) => (
              <option key={t} value={t} disabled={locked && t !== 'OTHER'}>
                {DOC_LABELS[t]}
              </option>
            ))}
          </select>
        </div>
        <div className="field">
          <label htmlFor="doc-file">File (PDF, PNG or JPG, up to 10 MB)</label>
          <input
            id="doc-file"
            ref={input}
            type="file"
            accept=".pdf,.png,.jpg,.jpeg,application/pdf,image/png,image/jpeg"
            onChange={(e) => {
              setFile(e.target.files?.[0] ?? null);
              setProblem(null);
            }}
          />
        </div>
        {problem && (
          <p role="alert" className="error">
            {problem}
          </p>
        )}
        {upload.error && (
          <p role="alert" className="error">
            {uploadErrorText(upload.error)}
          </p>
        )}
        <button type="submit" disabled={upload.isPending}>
          Upload
        </button>
      </form>
      {p.documents.length > 0 && (
        <table>
          <thead>
            <tr>
              <th scope="col">Type</th>
              <th scope="col">File</th>
              <th scope="col">Uploaded</th>
            </tr>
          </thead>
          <tbody>
            {p.documents.map((d) => (
              <tr key={d.id}>
                <td>{DOC_LABELS[d.docType]}</td>
                <td>{d.fileName}</td>
                <td>{formatLocal(d.uploadedAt)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

export function VendorProfile() {
  const profile = useVendorProfile();
  return (
    <section>
      <h1>Vetting &amp; Profile</h1>
      {profile.isPending && <p role="status">Loading…</p>}
      <ErrorAlert error={profile.error} />
      {profile.data && (
        <>
          <Summary p={profile.data} />
          <Documents p={profile.data} />
          <ProfileEdit p={profile.data} />
        </>
      )}
    </section>
  );
}
