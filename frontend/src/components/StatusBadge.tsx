import type { RfiStatus } from '../api/rfis';

const LABELS: Record<RfiStatus, string> = {
  DRAFT: 'Draft',
  LEGAL_REVIEW: 'Legal review',
  APPROVED: 'Approved',
  PUBLISHED: 'Published',
  CLOSED: 'Closed',
};

/** Statuses that mean "waiting on someone": drawn with the warm (orange) attention chip in the light theme. */
export const isPendingStatus = (status: RfiStatus): boolean => status === 'LEGAL_REVIEW';

export function StatusBadge({ status }: { status: RfiStatus }) {
  return <span className={`badge badge-${status.toLowerCase()}${isPendingStatus(status) ? ' badge-pending' : ''}`}>{LABELS[status] ?? status}</span>;
}

/** Responses exist (and the backend serves them to staff) once an RFI is published. */
export const hasResponses = (status: RfiStatus): boolean => status === 'PUBLISHED' || status === 'CLOSED';
