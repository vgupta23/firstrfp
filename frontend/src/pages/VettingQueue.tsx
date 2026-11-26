import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  downloadVendorDocument, getVendor, listVendors, prevetVendor, qualifyVendor, rejectVendor, staffKeys,
  type VendorSummary,
} from '../api/staff';
import type { VendorDocument, VendorProfile, VendorStatus } from '../api/vendor';
import { useAuth } from '../auth/AuthContext';
import { ADMIN, LEGAL } from '../auth/roles';
import { ErrorAlert } from '../components/ErrorAlert';
import { formatLocal } from '../components/formatDate';

type Filter = VendorStatus | 'ALL' | 'EXPIRING';

const FILTERS: Array<{ value: Filter; label: string }> = [
  { value: 'DOCS_SUBMITTED', label: 'Documents submitted' },
  { value: 'REGISTERED', label: 'Registered' },
  { value: 'QUALIFIED', label: 'Qualified' },
  { value: 'EXPIRING', label: 'Expiring soon (30 days)' },
  { value: 'REJECTED', label: 'Rejected' },
  { value: 'EXPIRED', label: 'Expired' },
  { value: 'ALL', label: 'All' },
];
const NOTE_MAX = 4000;
const DAY_MS = 86_400_000;

const pad = (n: number) => String(n).padStart(2, '0');
/** Value format of an <input type=datetime-local> (local time, minutes). */
function toLocalInput(d: Date): string {
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}
/** Default for "Qualified until": now + 12 months. */
function defaultUntil(): string {
  const d = new Date();
  d.setMonth(d.getMonth() + 12);
  return toLocalInput(d);
}
/** The ISO UTC instant to send, or an error message (must be in the future and at most 5 years ahead). */
function parseUntil(value: string): { iso: string } | { error: string } {
  const t = value ? new Date(value) : null;
  if (!t || Number.isNaN(t.getTime()) || t.getTime() <= Date.now()) return { error: 'Qualified until must be in the future' };
  const max = new Date();
  max.setFullYear(max.getFullYear() + 5);
  if (t.getTime() > max.getTime()) return { error: 'Qualified until can be at most 5 years ahead' };
  return { iso: t.toISOString() };
}

function saveBlob(blob: Blob, fileName: string): void {
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = fileName;
  document.body.appendChild(a);
  a.click();
  a.remove();
  // Firefox may start the download asynchronously; revoke later
  setTimeout(() => URL.revokeObjectURL(url), 30_000);
}

/** QUALIFIED with an end date inside the next 30 days (and not yet past). */
function expiringSoon(v: VendorSummary): boolean {
  if (v.status !== 'QUALIFIED' || !v.qualifiedUntil) return false;
  const t = new Date(v.qualifiedUntil).getTime();
  return t > Date.now() && t <= Date.now() + 30 * DAY_MS;
}

function Detail({ vendorId }: { vendorId: string }) {
  const { user } = useAuth();
  const roles = user?.roles ?? [];
  const isLegal = roles.includes(LEGAL);
  const canPrevet = isLegal || roles.includes(ADMIN);
  const qc = useQueryClient();
  const [note, setNote] = useState('');
  const [noteError, setNoteError] = useState<string | null>(null);
  const [until, setUntil] = useState(defaultUntil);

  const vendor = useQuery({ queryKey: staffKeys.vendor(vendorId), queryFn: () => getVendor(vendorId) });
  const done = (v: VendorProfile) => {
    qc.setQueryData(staffKeys.vendor(vendorId), v);
    void qc.invalidateQueries({ queryKey: staffKeys.vendorsAll });
    setNote('');
  };
  const qualify = useMutation({ mutationFn: ({ n, u }: { n: string; u: string }) => qualifyVendor(vendorId, n, u), onSuccess: done });
  const reject = useMutation({ mutationFn: (n: string) => rejectVendor(vendorId, n), onSuccess: done });
  const prevet = useMutation({ mutationFn: (u: string) => prevetVendor(vendorId, u), onSuccess: done });
  const download = useMutation({
    mutationFn: async (d: VendorDocument) => saveBlob(await downloadVendorDocument(vendorId, d.id), d.fileName),
  });
  const busy = qualify.isPending || reject.isPending || prevet.isPending;

  if (vendor.isPending) return <p role="status">Loading…</p>;
  if (vendor.error) return <ErrorAlert error={vendor.error} />;
  const v = vendor.data;
  const addr = v.addresses.registeredAddress;

  const clearErrors = () => {
    setNoteError(null);
    qualify.reset();
    reject.reset();
    prevet.reset();
  };
  const onReject = () => {
    clearErrors();
    const n = note.trim();
    if (!n) return setNoteError('A note is required to reject a vendor');
    if (n.length > NOTE_MAX) return setNoteError(`The note must be at most ${NOTE_MAX} characters`);
    reject.mutate(n);
  };
  const onQualify = () => {
    clearErrors();
    if (note.trim().length > NOTE_MAX) return setNoteError(`The note must be at most ${NOTE_MAX} characters`);
    const u = parseUntil(until);
    if ('error' in u) return setNoteError(u.error);
    qualify.mutate({ n: note.trim(), u: u.iso });
  };
  const onPrevet = () => {
    clearErrors();
    const u = parseUntil(until);
    if ('error' in u) return setNoteError(u.error);
    if (window.confirm(`Mark ${v.legalName} as pre-vetted and qualified, without document review?`)) prevet.mutate(u.iso);
  };
  const actionError = qualify.error ?? reject.error ?? prevet.error;

  return (
    <div className="panel panel-accent">
      <h2>{v.legalName} <span className={`badge${v.status === 'DOCS_SUBMITTED' ? ' badge-pending' : ''}`}>{v.status}</span></h2>
      <dl>
        <dt>Contact</dt><dd>{v.contactEmail}</dd>
        <dt>Entity type</dt><dd>{v.entityType}{v.dba ? `, DBA ${v.dba}` : ''}</dd>
        {v.qualifiedUntil && <><dt>Qualified until</dt><dd>{formatLocal(v.qualifiedUntil)}</dd></>}
        {v.expiredAt && <><dt>Expired</dt><dd>{formatLocal(v.expiredAt)}</dd></>}
        <dt>Tax ID</dt><dd>{v.taxIdLast4 ? `ending ${v.taxIdLast4}` : '—'}</dd>
        {addr && (<><dt>Registered address</dt><dd>{[addr.line1, addr.line2, addr.city, addr.state, addr.postalCode, addr.country].filter(Boolean).join(', ')}</dd></>)}
        <dt>Competent authority</dt>
        <dd>{v.competentAuthority.firstName} {v.competentAuthority.lastName}, {v.competentAuthority.title}, {v.competentAuthority.phone}</dd>
      </dl>
      <h3>Owners</h3>
      <ul>
        {v.owners.map((o, i) => <li key={i}>{o.name} ({o.title}), {o.ownershipPercent}%</li>)}
      </ul>
      <h3>Documents</h3>
      {v.documents.length === 0 && <p className="muted">No documents uploaded.</p>}
      <ul>
        {v.documents.map((d) => (
          <li key={d.id}>
            <span>{d.fileName}</span> <span className="muted">({d.docType}, {formatLocal(d.uploadedAt)}{d.current ? '' : ', superseded'})</span>{' '}
            <button type="button" disabled={download.isPending} onClick={() => download.mutate(d)}>Download</button>
          </li>
        ))}
      </ul>
      <ErrorAlert error={download.error} />
      {v.decisionNote && <p><strong>Decision note:</strong> {v.decisionNote}</p>}

      {(isLegal || canPrevet) && (
        <div>
          {isLegal && (
            <>
              <label htmlFor="decision-note">Decision note</label>
              <textarea id="decision-note" rows={3} value={note} onChange={(e) => setNote(e.target.value)} />
              <p className="muted">{note.length}/{NOTE_MAX}. Required to reject, optional to qualify.</p>
            </>
          )}
          <label htmlFor="qualified-until">Qualified until (optional, local time)</label>
          <input id="qualified-until" type="datetime-local" value={until} onChange={(e) => setUntil(e.target.value)} />
          <p className="muted">Defaults to 12 months from now; at most 5 years ahead. Used by Qualify and Pre-vet.</p>
          {noteError && <p role="alert" className="error">{noteError}</p>}
          {!noteError && <ErrorAlert error={actionError} />}
          <div className="row">
            {isLegal && <button type="button" disabled={busy} onClick={onQualify}>Qualify</button>}
            {isLegal && <button type="button" disabled={busy} onClick={onReject}>Reject</button>}
            {canPrevet && <button type="button" disabled={busy} onClick={onPrevet}>Pre-vet</button>}
          </div>
        </div>
      )}
    </div>
  );
}

export function VettingQueue() {
  const [status, setStatus] = useState<Filter>('DOCS_SUBMITTED');
  const [selected, setSelected] = useState<string | null>(null);
  const list = useQuery({ queryKey: staffKeys.vendors(status === 'EXPIRING' ? 'QUALIFIED' : status),
    queryFn: () => listVendors(status === 'EXPIRING' ? 'QUALIFIED' : status),
  });
  const rows = status === 'EXPIRING' ? list.data?.filter(expiringSoon) : list.data;

  return (
    <section>
      <h1>Vendors</h1>
      <div className="row">
        <label htmlFor="vendor-status">Status</label>
        <select id="vendor-status" value={status} onChange={(e) => setStatus(e.target.value as Filter)}>
          {FILTERS.map((f) => <option key={f.value} value={f.value}>{f.label}</option>)}
        </select>
      </div>
      <ErrorAlert error={list.error} />
      {list.isPending && <p role="status">Loading…</p>}
      {rows && rows.length === 0 && <p>No vendors in this status.</p>}
      {rows && rows.length > 0 && (
        <table>
          <thead><tr><th>Company</th><th>Contact</th><th>Status</th><th>Qualified until</th><th>Expired</th><th>Updated</th><th /></tr></thead>
          <tbody>
            {rows.map((v: VendorSummary) => (
              <tr key={v.id}>
                <td>{v.legalName}</td>
                <td>{v.contactEmail}</td>
                <td>{v.status}</td>
                <td data-label="Qualified until">{v.qualifiedUntil ? formatLocal(v.qualifiedUntil) : '—'}</td>
                <td data-label="Expired">{v.expiredAt ? formatLocal(v.expiredAt) : '—'}</td>
                <td>{formatLocal(v.updatedAt)}</td>
                <td><button type="button" aria-label={`Review ${v.legalName}`} onClick={() => setSelected(v.id)}>Review</button></td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {selected && <Detail key={selected} vendorId={selected} />}
    </section>
  );
}
