import { useQuery } from '@tanstack/react-query';
import { getHistory, rfiKeys } from '../api/rfis';
import { ErrorAlert } from './ErrorAlert';
import { formatLocal } from './formatDate';

const shortId = (id: string | null) => (id ? id.slice(0, 8) : 'system');

/** RFI history in the order the server returns it (oldest first). */
export function AuditTimeline({ rfiId }: { rfiId: string }) {
  const q = useQuery({ queryKey: rfiKeys.history(rfiId), queryFn: () => getHistory(rfiId) });
  return (
    <section aria-label="History" className="panel">
      <h2>History</h2>
      <ErrorAlert error={q.error} />
      {q.isPending && <p role="status">Loading history…</p>}
      {q.data && q.data.length === 0 && <p>No history yet.</p>}
      {q.data && q.data.length > 0 && (
        <ol className="timeline">
          {q.data.map((e) => (
            <li key={e.seq}>
              <strong>{e.action}</strong> <span title={e.actorId ?? undefined}>by {shortId(e.actorId)}</span>{' '}
              <time dateTime={e.at}>{formatLocal(e.at)}</time>
            </li>
          ))}
        </ol>
      )}
    </section>
  );
}
