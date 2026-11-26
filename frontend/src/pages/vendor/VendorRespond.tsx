import { useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiError } from '../../api/client';
import { getVendorResponse, getVendorRfi, saveVendorResponse, vendorKeys } from '../../api/vendor';
import { ErrorAlert } from '../../components/ErrorAlert';
import { RetryableLazy } from '../../components/RetryableLazy';
import { Countdown } from '../../components/Countdown';
import { formatLocal } from '../../components/formatDate';
import { parseObject } from '../../components/surveyJson';
import { AttachmentsPanel } from '../../components/AttachmentsPanel';

const loadSurvey = () => import('../../components/SurveyRespond');

export function VendorRespond() {
  const { id = '' } = useParams();
  const qc = useQueryClient();
  const rfi = useQuery({ queryKey: vendorKeys.rfi(id), queryFn: () => getVendorRfi(id), retry: false });
  const existing = useQuery({ queryKey: vendorKeys.response(id), queryFn: () => getVendorResponse(id) });
  const answers = useRef<Record<string, unknown> | null>(null);
  const [closedMeanwhile, setClosedMeanwhile] = useState(false);
  const [saved, setSaved] = useState(false);

  const save = useMutation({
    mutationFn: () => saveVendorResponse(id, JSON.stringify(answers.current ?? {})),
    onMutate: () => setSaved(false),
    onSuccess: (savedResponse) => {
      setSaved(true);
      qc.setQueryData(vendorKeys.response(id), savedResponse);
      void qc.invalidateQueries({ queryKey: vendorKeys.responses });
    },
    onError: (e) => {
      if (e instanceof ApiError && e.status === 409) setClosedMeanwhile(true);
    },
  });

  const back = (
    <p>
      <Link to="/vendor/rfis">← Active RFIs</Link>
    </p>
  );

  if (rfi.isPending || existing.isPending) {
    return <p role="status">Loading…</p>;
  }
  if (rfi.error) {
    const notFound = rfi.error instanceof ApiError && rfi.error.status === 404;
    return (
      <section>
        {back}
        {notFound ? (
          <p role="alert" className="error">
            This RFI is not available. It may have closed or been withdrawn.
          </p>
        ) : (
          <ErrorAlert error={rfi.error} />
        )}
      </section>
    );
  }
  if (existing.error) {
    return (
      <section>
        {back}
        <ErrorAlert error={existing.error} />
      </section>
    );
  }

  const r = rfi.data;
  const readOnly = r.status === 'CLOSED' || closedMeanwhile;
  return (
    <section>
      {back}
      <h1>{r.title}</h1>
      <p className="muted">
        {r.rfiNumber} · Deadline: {formatLocal(r.closeAt)} <Countdown closeAt={r.closeAt} />
      </p>
      {r.description && <p>{r.description}</p>}
      <AttachmentsPanel rfiId={id} canEdit={false} />
      {readOnly && (
        <p className="banner">This RFI is closed. Your response can no longer be changed.</p>
      )}
      <RetryableLazy
        load={loadSurvey}
        label="The response form"
        componentProps={{
          rfiId: id,
          surveyJson: r.surveyJson,
          answersJson: existing.data?.answersJson ?? '{}',
          savedAnswersJson: existing.data?.answersJson,
          readOnly,
          onChange: (a: Record<string, unknown>) => {
            answers.current = a;
            setSaved(false);
          },
        }}
      />
      {!readOnly && (
        <div className="row">
          <button
            type="button"
            disabled={save.isPending}
            onClick={() => {
              answers.current ??= parseObject(existing.data?.answersJson);
              save.mutate();
            }}
          >
            Save
          </button>
          {saved && <span role="status">Response saved.</span>}
        </div>
      )}
      {save.error && (
        <p role="alert" className="error">
          {closedMeanwhile ? 'This RFI has closed; your response can no longer be changed.' : (save.error as Error).message}
        </p>
      )}
    </section>
  );
}
