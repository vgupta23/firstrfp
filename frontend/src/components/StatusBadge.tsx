import type { RfiStatus } from '../api/rfis';

const LABELS: Record<RfiStatus, string> = {
  DRAFT: 'Draft',
  LEGAL_REVIEW: 'Legal review',
  APPROVED: 'Approved',
  PUBLISHED: 'Published',
  CLOSED: 'Closed',
};

export function StatusBadge({ status }: { status: RfiStatus }) {
  return <span className={`badge badge-${status.toLowerCase()}`}>{LABELS[status] ?? status}</span>;
}
