import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useMutation, useQuery } from '@tanstack/react-query';
import { exportResponses, getRfi, listResponses, type ExportFormat, listVersions, rfiKeys, type RfiVersion, type StaffResponse } from '../api/rfis';
import { ErrorAlert } from '../components/ErrorAlert';
import { RetryableLazy } from '../components/RetryableLazy';
import { formatLocal } from '../components/formatDate';
import { saveBlob } from '../components/saveBlob';

const loadViewer = () => import('../components/ResponseViewer');

function Detail({ response, versions }: { response: StaffResponse; versions: RfiVersion[] }) {
  const version = versions.find((v) => v.id === response.versionId);
  if (!version) {
    return <p role="alert" className="error">The survey version this vendor answered is not available.</p>;
  }
  return (
    <RetryableLazy
      load={loadViewer}
      label="The response viewer"
      componentProps={{ surveyJson: version.surveyJson, answersJson: response.submittedJson }}
    />
  );
}

export function RfiResponses() {
  const { id = '' } = useParams();
  const [openId, setOpenId] = useState<string | null>(null);
  const responses = useQuery({ queryKey: rfiKeys.responses(id), queryFn: () => listResponses(id) });
  const versions = useQuery({ queryKey: rfiKeys.versions(id), queryFn: () => listVersions(id) });

  const rfi = useQuery({ queryKey: rfiKeys.detail(id), queryFn: () => getRfi(id) });
  const download = useMutation({
    mutationFn: async (format: ExportFormat) => {
      const stamp = new Date().toISOString().slice(0, 10).replaceAll('-', '');
      const number = rfi.data?.rfiNumber?.replace(/[^A-Za-z0-9._-]/g, '');
      const base = number ? `${number}-responses` : 'responses';
      saveBlob(await exportResponses(id, format), `${base}-${stamp}.${format}`);
    },
  });

  return (
    <section>
      <p>
        <Link to={`/rfis/${id}`}>← RFI</Link>
      </p>
      <h1>Responses</h1>
      <ErrorAlert error={responses.error} />
      {responses.isPending && <p role="status">Loading…</p>}
      {responses.data && responses.data.length === 0 && <p>No responses yet</p>}
      {responses.data && responses.data.length > 0 && (
        <div className="actions">
          <button type="button" disabled={download.isPending} onClick={() => download.mutate('csv')}>
            Export CSV
          </button>{' '}
          <button type="button" disabled={download.isPending} onClick={() => download.mutate('xlsx')}>
            Export Excel
          </button>
          {download.isPending && <p role="status">Preparing export…</p>}
          <ErrorAlert error={download.error} />
        </div>
      )}
      {responses.data && responses.data.length > 0 && (
        <table>
          <thead>
            <tr>
              <th scope="col">Vendor</th>
              <th scope="col">Submitted</th>
              <th scope="col">Updated</th>
              <th scope="col">
                <span className="visually-hidden">Actions</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {responses.data.map((r) => {
              const open = openId === r.id;
              return [
                <tr key={r.id}>
                  <td>{r.vendorName}</td>
                  <td>{formatLocal(r.submittedAt)}</td>
                  <td>{formatLocal(r.updatedAt)}</td>
                  <td>
                    <button
                      type="button"
                      aria-expanded={open}
                      aria-label={`${open ? 'Hide' : 'View'} response from ${r.vendorName}`}
                      onClick={() => setOpenId(open ? null : r.id)}
                    >
                      {open ? 'Hide' : 'View'}
                    </button>
                  </td>
                </tr>,
                open && (
                  <tr key={`${r.id}-detail`}>
                    <td colSpan={4}>
                      {versions.isPending && <p role="status">Loading…</p>}
                      <ErrorAlert error={versions.error} />
                      {versions.data && <Detail response={r} versions={versions.data} />}
                    </td>
                  </tr>
                ),
              ];
            })}
          </tbody>
        </table>
      )}
    </section>
  );
}
