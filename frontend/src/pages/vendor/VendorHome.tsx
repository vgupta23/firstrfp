import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { listVendorResponses, listVendorRfis, vendorKeys, type VendorProfile } from '../../api/vendor';
import { ErrorAlert } from '../../components/ErrorAlert';
import { StatusBadge } from '../../components/StatusBadge';
import { ResponseStatusChip } from '../../components/ResponseStatusChip';
import { Countdown } from '../../components/Countdown';
import { formatLocal } from '../../components/formatDate';
import { isActivelyQualified, useVendorProfile } from './common';

function Banner({ profile }: { profile: VendorProfile }) {
  const link = <Link to="/vendor/profile">Vetting &amp; Profile</Link>;
  switch (profile.status) {
    case 'REGISTERED':
      return (
        <p className="banner">
          Complete your profile and upload your NDA and credit-check documents. {link}
        </p>
      );
    case 'DOCS_SUBMITTED':
      return <p className="banner">Under review by Legal. {link}</p>;
    case 'QUALIFIED': {
      const until = profile.qualifiedUntil ? new Date(profile.qualifiedUntil) : null;
      if (!until) return <p className="banner banner-ok">You are qualified.</p>;
      const days = Math.ceil((until.getTime() - Date.now()) / 86_400_000);
      return (
        <div className="banner banner-ok">
          <p>You are qualified - valid until {formatLocal(profile.qualifiedUntil!)}.</p>
          {days <= 30 && (
            <p role="alert" className="banner-warn">
              Your qualification expires in {Math.max(days, 0)} {days === 1 ? 'day' : 'days'}. Prepare updated NDA and
              credit-check documents to upload after it expires.
            </p>
          )}
        </div>
      );
    }
    case 'REJECTED':
      return (
        <div className="banner">
          <p>Your registration was not approved.</p>
          {profile.decisionNote && <p>{profile.decisionNote}</p>}
          <p>{link}</p>
        </div>
      );
    case 'EXPIRED':
      return (
        <p className="banner">
          Your qualification has expired — upload new NDA and credit-check documents. {link}
        </p>
      );
  }
}

export function VendorHome() {
  const profile = useVendorProfile();
  const responses = useQuery({ queryKey: vendorKeys.responses, queryFn: listVendorResponses });
  const qualified = isActivelyQualified(profile.data);
  const open = useQuery({ queryKey: vendorKeys.rfis, queryFn: listVendorRfis, enabled: qualified });

  return (
    <section>
      <h1>Dashboard</h1>
      {profile.isPending && <p role="status">Loading…</p>}
      <ErrorAlert error={profile.error} />
      {profile.data && <Banner profile={profile.data} />}

      {qualified && open.data && open.data.length > 0 && (
        <>
          <h2>Open RFIs</h2>
          <ul aria-label="Open RFIs">
            {open.data.map((r) => (
              <li key={r.id}>
                <Link to={`/vendor/rfis/${encodeURIComponent(r.id)}`}>
                  {r.rfiNumber} {r.title}
                </Link>{' '}
                - deadline {formatLocal(r.closeAt)} <Countdown closeAt={r.closeAt} />
              </li>
            ))}
          </ul>
        </>
      )}

      <h2>Your responses</h2>
      {responses.isPending && <p role="status">Loading…</p>}
      <ErrorAlert error={responses.error} />
      {responses.data && responses.data.length === 0 && <p>You have not responded to any RFI yet.</p>}
      {responses.data && responses.data.length > 0 && (
        <table>
          <thead>
            <tr>
              <th scope="col">RFI</th>
              <th scope="col">Title</th>
              <th scope="col">RFI status</th>
              <th scope="col">Your response</th>
              <th scope="col">Last updated</th>
              <th scope="col">
                <span className="visually-hidden">Actions</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {responses.data.map((r) => (
              <tr key={r.rfiId}>
                <td>{r.rfiNumber}</td>
                <td>{r.title}</td>
                <td>
                  <StatusBadge status={r.rfiStatus} />
                </td>
                <td>
                  <ResponseStatusChip status={r.status} submittedAt={r.submittedAt} />
                </td>
                <td>{formatLocal(r.updatedAt)}</td>
                <td>
                  {(() => {
                    // Editing needs a QUALIFIED vendor and a still-open RFI; everything else is read-only history.
                    const edit = r.rfiStatus === 'PUBLISHED' && qualified;
                    return (
                      <Link
                        to={`/vendor/${edit ? 'rfis' : 'responses'}/${encodeURIComponent(r.rfiId)}`}
                        aria-label={`${edit ? 'Edit' : 'View'} response for ${r.rfiNumber}`}
                      >
                        {edit ? 'Edit response' : 'View response'}
                      </Link>
                    );
                  })()}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
