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

const FILTERS: Array<{ value: VendorStatus | 'ALL'; label: string }> = [
  { value: 'DOCS_SUBMITTED', label: 'Documents submitted' },
  { value: 'REGISTERED', label: 'Registered' },
  { value: 'QUALIFIED', label: 'Qualified' },
  { value: 'REJECTED', label: 'Rejected' },
  { value: 'EXPIRED', label: 'Expired' },
  { value: 'ALL', label: 'All' },
];
const NOTE_MAX = 4000;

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

function Detail({ vendorId }: { vendorId: string }) {
  const { user } = useAuth();
  const roles = user?.roles ?? [];
  const isLegal = roles.includes(LEGAL);
  const canPrevet = isLegal || roles.includes(ADMIN);
  const qc = useQueryClient();
  const [note, setNote] = useState('');
  const [noteError, setNoteError] = useState<string | null>(null);

  const vendor = useQuery({ queryKey: staffKeys.vendor(vendorId), queryFn: () => getVendor(vendorId) });
  const done = (v: VendorProfile) => {
    qc.setQueryData(staffKeys.vendor(vendorId), v);
    void qc.invalidateQueries({ queryKey: staffKeys.vendorsAll });
    setNote('');
  };
  const qualify = useMutation({ mutationFn: (n: string) => qualifyVendor(vendorId, n), onSuccess: done });
  const reject = useMutation({ mutationFn: (n: string) => rejectVendor(vendorId, n), onSuccess: done });
  const prevet = useMutation({ mutationFn: () => prevetVendor(vendorId), onSuccess: done });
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
    qualify.mutate(note.trim());
  };
  const onPrevet = () => {
    clearErrors();
    if (window.confirm(`Mark ${v.legalName} as pre-vetted and qualified, without document review?`)) prevet.mutate();
  };
  const actionError = qualify.error ?? reject.error ?? prevet.error;

  return (
    <div className="panel">
      <h2>{v.legalName} <span className="badge">{v.status}</span></h2>
      <dl>
        <dt>Contact</dt><dd>{v.contactEmail}</dd>
        <dt>Entity type</dt><dd>{v.entityType}{v.dba ? `, DBA ${v.dba}` : ''}</dd>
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
  const [status, setStatus] = useState<VendorStatus | 'ALL'>('DOCS_SUBMITTED');
  const [selected, setSelected] = useState<string | null>(null);
  const list = useQuery({ queryKey: staffKeys.vendors(status), queryFn: () => listVendors(status) });

  return (
    <section>
      <h1>Vendors</h1>
      <div className="row">
        <label htmlFor="vendor-status">Status</label>
        <select id="vendor-status" value={status} onChange={(e) => setStatus(e.target.value as VendorStatus | 'ALL')}>
          {FILTERS.map((f) => <option key={f.value} value={f.value}>{f.label}</option>)}
        </select>
      </div>
      <ErrorAlert error={list.error} />
      {list.isPending && <p role="status">Loading…</p>}
      {list.data && list.data.length === 0 && <p>No vendors in this status.</p>}
      {list.data && list.data.length > 0 && (
        <table>
          <thead><tr><th>Company</th><th>Contact</th><th>Status</th><th>Updated</th><th /></tr></thead>
          <tbody>
            {list.data.map((v: VendorSummary) => (
              <tr key={v.id}>
                <td>{v.legalName}</td>
                <td>{v.contactEmail}</td>
                <td>{v.status}</td>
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
