import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { listVendorResponses, listVendorRfis, vendorKeys } from '../../api/vendor';
import { ErrorAlert } from '../../components/ErrorAlert';
import { Countdown } from '../../components/Countdown';
import { formatLocal } from '../../components/formatDate';
import { useVendorProfile } from './common';

function Rfis() {
  const rfis = useQuery({ queryKey: vendorKeys.rfis, queryFn: listVendorRfis });
  const responses = useQuery({ queryKey: vendorKeys.responses, queryFn: listVendorResponses });
  const responded = new Set((responses.data ?? []).filter((r) => r.status === 'SUBMITTED').map((r) => r.rfiId));
  return (
    <>
      {rfis.isPending && <p role="status">Loading…</p>}
      <ErrorAlert error={rfis.error} />
      {rfis.data && rfis.data.length === 0 && <p>There are no active RFIs right now.</p>}
      {rfis.data && rfis.data.length > 0 && (
        <table>
          <thead>
            <tr>
              <th scope="col">RFI</th>
              <th scope="col">Title</th>
              <th scope="col">Deadline</th>
              <th scope="col">Your response</th>
            </tr>
          </thead>
          <tbody>
            {rfis.data.map((r) => (
              <tr key={r.id}>
                <td>{r.rfiNumber}</td>
                <td>
                  <Link to={`/vendor/rfis/${encodeURIComponent(r.id)}`}>{r.title}</Link>
                </td>
                <td>
                  {formatLocal(r.closeAt)} <Countdown closeAt={r.closeAt} />
                </td>
                <td>{responded.has(r.id) ? 'Responded' : 'Not yet'}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </>
  );
}

export function VendorRfiList() {
  const profile = useVendorProfile();
  return (
    <section>
      <h1>Active RFIs</h1>
      {profile.isPending && <p role="status">Loading…</p>}
      <ErrorAlert error={profile.error} />
      {profile.data && profile.data.status !== 'QUALIFIED' && (
        <p className="banner">
          Active RFIs are available once you are qualified. <Link to="/vendor/profile">Vetting &amp; Profile</Link>
        </p>
      )}
      {profile.data?.status === 'QUALIFIED' && <Rfis />}
    </section>
  );
}
