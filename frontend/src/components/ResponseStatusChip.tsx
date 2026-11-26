import type { ResponseStatus } from '../api/vendor';
import { formatLocal } from './formatDate';

interface Props {
  status: ResponseStatus | null;
  submittedAt?: string | null;
  /** The draft differs from the submitted version. */
  revised?: boolean;
}

/** Draft / Submitted <time> / Withdrawn / Submitted — revised draft pending. */
export function responseStatusLabel({ status, submittedAt, revised }: Props): string {
  switch (status) {
    case 'SUBMITTED':
      return revised ? 'Submitted — revised draft pending' : `Submitted ${formatLocal(submittedAt)}`;
    case 'WITHDRAWN':
      return 'Withdrawn';
    default:
      return 'Draft';
  }
}

export function ResponseStatusChip(props: Props) {
  return <span className={`badge badge-response-${(props.status ?? 'DRAFT').toLowerCase()}`}>{responseStatusLabel(props)}</span>;
}
