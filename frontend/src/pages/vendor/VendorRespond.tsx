import { useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiError } from '../../api/client';
import {
  getVendorResponse,
  getVendorRfi,
  saveVendorResponse,
  submitVendorResponse,
  vendorKeys,
  withdrawVendorResponse,
  type OwnResponse,
} from '../../api/vendor';
import { ResponseStatusChip } from '../../components/ResponseStatusChip';
import { ErrorAlert } from '../../components/ErrorAlert';
import { RetryableLazy } from '../../components/RetryableLazy';
import { Countdown } from '../../components/Countdown';
import { formatLocal } from '../../components/formatDate';
import { parseObject } from '../../components/surveyJson';
import { AttachmentsPanel } from '../../components/AttachmentsPanel';
import { VendorAddenda } from '../../components/AddendumPanel';
import { VendorClarificationsSection } from '../../components/ClarificationsPanel';

const loadSurvey = () => import('../../components/SurveyRespond');

export function VendorRespond() {
  const { id = '' } = useParams();
  const qc = useQueryClient();
  const rfi = useQuery({ queryKey: vendorKeys.rfi(id), queryFn: () => getVendorRfi(id), retry: false });
  const existing = useQuery({ queryKey: vendorKeys.response(id), queryFn: () => getVendorResponse(id) });
  const answers = useRef<Record<string, unknown> | null>(null);
  const validate = useRef<(() => boolean) | null>(null);
  const [closedMeanwhile, setClosedMeanwhile] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [invalid, setInvalid] = useState(false);
  const [dirty, setDirty] = useState(false);

  const onDone = (message: string) => (response: OwnResponse) => {
    setNotice(message);
    setDirty(false);
    qc.setQueryData(vendorKeys.response(id), response);
    void qc.invalidateQueries({ queryKey: vendorKeys.responses });
    void qc.invalidateQueries({ queryKey: vendorKeys.responseDetail(id) });
  };
  const onFail = (e: unknown) => {
    if (e instanceof ApiError && e.status === 409) setClosedMeanwhile(true);
  };
  const current = () => JSON.stringify(answers.current ?? parseObject(existing.data?.draftJson ?? undefined));

  const save = useMutation({
    mutationFn: () => saveVendorResponse(id, current()),
    onMutate: () => setNotice(null),
    onSuccess: onDone('Draft saved.'),
    onError: onFail,
  });
  const submit = useMutation({
    // the current answers travel with the request, so nothing unsaved is lost or submitted stale
    mutationFn: () => submitVendorResponse(id, current()),
    onMutate: () => setNotice(null),
    onSuccess: (r) => onDone(`Response submitted ${formatLocal(r.submittedAt)}.`)(r),
    onError: onFail,
  });
  const withdraw = useMutation({
    mutationFn: () => withdrawVendorResponse(id),
    onMutate: () => setNotice(null),
    onSuccess: onDone('Response withdrawn. Staff can no longer see it; you can submit again before the deadline.'),
    onError: onFail,
  });
  const busy = save.isPending || submit.isPending || withdraw.isPending;
  const failure = save.error ?? submit.error ?? withdraw.error;

  const onSubmit = () => {
    setInvalid(false);
    if (validate.current && !validate.current()) {
      setInvalid(true);
      return;
    }
    if (window.confirm('Submit your response? Staff will see this version, and you will get a confirmation email.')) {
      submit.mutate();
    }
  };
  const onWithdraw = () => {
    if (window.confirm('Withdraw your response? Staff will no longer see it. You can submit again until the deadline.')) {
      withdraw.mutate();
    }
  };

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
  const resp = existing.data;
  const deadlinePassed = r.closeAt !== null && Date.parse(r.closeAt) <= Date.now();
  const readOnly = r.status === 'CLOSED' || closedMeanwhile || deadlinePassed;
  const revised = resp?.status === 'SUBMITTED' && (resp.hasUnsubmittedChanges || dirty);
  return (
    <section>
      {back}
      <h1>{r.title}</h1>
      <p className="muted">
        {r.rfiNumber} · Deadline: {formatLocal(r.closeAt)} <Countdown closeAt={r.closeAt} />
      </p>
      <p>
        Your response: <ResponseStatusChip status={resp?.status ?? null} submittedAt={resp?.submittedAt} revised={revised} />
      </p>
      {r.description && <p>{r.description}</p>}
      <AttachmentsPanel rfiId={id} canEdit={false} />
      <VendorAddenda rfiId={id} closeAt={r.closeAt} />
      <VendorClarificationsSection rfiId={id} readOnly={readOnly} />
      {readOnly && (
        <p className="banner">
          {r.status === 'CLOSED' || closedMeanwhile
            ? 'This RFI is closed. Your response can no longer be changed.'
            : 'The response deadline has passed. Your response can no longer be changed.'}
        </p>
      )}
      {!readOnly && revised && <p className="banner">You have unsubmitted changes. Submit your response to share them.</p>}
      <RetryableLazy
        load={loadSurvey}
        label="The response form"
        componentProps={{
          rfiId: id,
          surveyJson: r.surveyJson,
          answersJson: resp?.draftJson ?? '{}',
          savedAnswersJson: resp?.draftJson ?? undefined,
          submittedAnswersJson: resp?.submittedJson,
          validateRef: validate,
          readOnly,
          onChange: (a: Record<string, unknown>) => {
            answers.current = a;
            setNotice(null);
            setDirty(true);
          },
        }}
      />
      {!readOnly && (
        <div className="row">
          <button type="button" disabled={busy} onClick={() => save.mutate()}>
            Save draft
          </button>
          <button type="button" disabled={busy} onClick={onSubmit}>
            Submit response
          </button>
          {resp?.status === 'SUBMITTED' && (
            <button type="button" disabled={busy} onClick={onWithdraw}>
              Withdraw
            </button>
          )}
          {notice && <span role="status">{notice}</span>}
        </div>
      )}
      {invalid && (
        <p role="alert" className="error">
          Please correct the highlighted answers before submitting.
        </p>
      )}
      {!!failure && (
        <p role="alert" className="error">
          {closedMeanwhile ? 'This RFI has closed; your response can no longer be changed.' : (failure as Error).message}
        </p>
      )}
    </section>
  );
}
