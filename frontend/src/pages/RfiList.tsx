import { useId, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useAuth } from '../auth/AuthContext';
import { STAFF, SME } from '../auth/roles';
import { createRfi, listRfis, rfiKeys, type RfiScope } from '../api/rfis';
import { ErrorAlert } from '../components/ErrorAlert';
import { hasResponses, StatusBadge } from '../components/StatusBadge';
import { formatLocal } from '../components/formatDate';

const TABS: Array<{ scope: RfiScope; label: string }> = [
  { scope: 'active', label: 'Active' },
  { scope: 'history', label: 'History' },
];

function NewRfiForm({ onCancel }: { onCancel(): void }) {
  const id = useId();
  const navigate = useNavigate();
  const qc = useQueryClient();
  const [title, setTitle] = useState('');
  const [description, setDescription] = useState('');
  const [closeAt, setCloseAt] = useState('');

  const create = useMutation({
    mutationFn: createRfi,
    onSuccess: (rfi) => {
      void qc.invalidateQueries({ queryKey: ['rfis', 'list'] });
      navigate(`/rfis/${rfi.id}`);
    },
  });

  const submit = (e: FormEvent) => {
    e.preventDefault();
    const when = closeAt ? new Date(closeAt) : null;
    create.mutate({
      title: title.trim(),
      description: description.trim() || undefined,
      closeAt: when && !Number.isNaN(when.getTime()) ? when.toISOString() : undefined,
    });
  };

  return (
    <form onSubmit={submit} aria-label="New RFI" className="panel">
      <div className="field">
        <label htmlFor={`${id}-t`}>Title</label>
        <input id={`${id}-t`} value={title} onChange={(e) => setTitle(e.target.value)} required maxLength={512} />
      </div>
      <div className="field">
        <label htmlFor={`${id}-d`}>Description</label>
        <textarea id={`${id}-d`} value={description} onChange={(e) => setDescription(e.target.value)} maxLength={10000} />
      </div>
      <div className="field">
        <label htmlFor={`${id}-c`}>Close date (your local time)</label>
        <input id={`${id}-c`} type="datetime-local" value={closeAt} onChange={(e) => setCloseAt(e.target.value)} />
      </div>
      <ErrorAlert error={create.error} />
      <button type="submit" disabled={create.isPending || !title.trim()}>
        Create
      </button>{' '}
      <button type="button" onClick={onCancel}>
        Cancel
      </button>
    </form>
  );
}

export function RfiList() {
  const { user } = useAuth();
  const [scope, setScope] = useState<RfiScope>('active');
  const [creating, setCreating] = useState(false);
  const isSme = !!user?.roles.includes(SME);
  const isStaff = !!user?.roles.some((r) => STAFF.includes(r));
  const list = useQuery({ queryKey: rfiKeys.list(scope), queryFn: () => listRfis(scope) });

  return (
    <section>
      <h1>RFIs</h1>
      <div className="toolbar">
        <div role="tablist" aria-label="RFI scope">
          {TABS.map((t) => (
            <button
              key={t.scope}
              type="button"
              role="tab"
              id={`tab-${t.scope}`}
              aria-selected={scope === t.scope}
              aria-controls="rfi-panel"
              onClick={() => setScope(t.scope)}
            >
              {t.label}
            </button>
          ))}
        </div>
        {isSme && !creating && (
          <button type="button" onClick={() => setCreating(true)}>
            New RFI
          </button>
        )}
      </div>
      {isSme && creating && <NewRfiForm onCancel={() => setCreating(false)} />}
      <div role="tabpanel" id="rfi-panel" aria-labelledby={`tab-${scope}`}>
        <ErrorAlert error={list.error} />
        {list.isPending && <p role="status">Loading…</p>}
        {list.data && list.data.length === 0 && <p>No RFIs.</p>}
        {list.data && list.data.length > 0 && (
          <table>
            <thead>
              <tr>
                <th scope="col">Number</th>
                <th scope="col">Title</th>
                <th scope="col">Status</th>
                <th scope="col">Closes</th>
                <th scope="col">
                  <span className="visually-hidden">Responses</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {list.data.map((r) => (
                <tr key={r.id}>
                  <td>{r.rfiNumber}</td>
                  <td>
                    <Link to={`/rfis/${r.id}`}>{r.title}</Link>
                  </td>
                  <td>
                    <StatusBadge status={r.status} />
                  </td>
                  <td>{formatLocal(r.closeAt)}</td>
                  <td>
                    {isStaff && hasResponses(r.status) && (
                      <Link to={`/rfis/${r.id}/responses`} aria-label={`Responses for ${r.title}`}>
                        Responses
                      </Link>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </section>
  );
}
