import { Link, useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { getVendorResponseDetail, vendorKeys } from '../../api/vendor';
import { ErrorAlert } from '../../components/ErrorAlert';
import { RetryableLazy } from '../../components/RetryableLazy';
import { StatusBadge } from '../../components/StatusBadge';
import { ResponseStatusChip } from '../../components/ResponseStatusChip';
import { formatLocal } from '../../components/formatDate';
import { VendorAddenda } from '../../components/AddendumPanel';

const loadViewer = () => import('../../components/ResponseViewer');

/** Read-only view of the vendor's own response, using the frozen survey version they answered. */
export function VendorResponseView() {
  const { rfiId = '' } = useParams();
  const detail = useQuery({
    queryKey: vendorKeys.responseDetail(rfiId),
    queryFn: () => getVendorResponseDetail(rfiId),
    retry: false,
  });
  return (
    <section>
      <p>
        <Link to="/vendor">← Dashboard</Link>
      </p>
      {detail.isPending && <p role="status">Loading…</p>}
      {detail.error && <ErrorAlert error={detail.error} />}
      {detail.data && (
        <>
          <h1>{detail.data.title}</h1>
          <p className="muted">
            {detail.data.rfiNumber} · <StatusBadge status={detail.data.rfiStatus} /> ·{' '}
            <ResponseStatusChip status={detail.data.status} submittedAt={detail.data.submittedAt} /> · Last updated {formatLocal(detail.data.updatedAt)}
          </p>
          <VendorAddenda rfiId={rfiId} closeAt={null} />
          <RetryableLazy
            load={loadViewer}
            label="The response viewer"
            componentProps={{ surveyJson: detail.data.surveyJson, answersJson: detail.data.answersJson }}
          />
        </>
      )}
    </section>
  );
}
