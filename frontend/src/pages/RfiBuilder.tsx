import { useMemo, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useAuth } from '../auth/AuthContext';
import { LEGAL, SME, STAFF } from '../auth/roles';
import {
  extendDeadline,
  getRfi,
  promoteQuestion,
  rfiKeys,
  runWorkflow,
  saveSurvey,
  setDeadline,
  type Rfi,
  type RfiStatus,
  type WorkflowAction,
} from '../api/rfis';
import { ErrorAlert } from '../components/ErrorAlert';
import { RetryableLazy } from '../components/RetryableLazy';
import { QuestionBankPicker } from '../components/QuestionBankPicker';
import { AuditTimeline } from '../components/AuditTimeline';
import { AttachmentsPanel } from '../components/AttachmentsPanel';
import { AddendumPanel } from '../components/AddendumPanel';
import { ClarificationsPanel } from '../components/ClarificationsPanel';
import { hasResponses, StatusBadge } from '../components/StatusBadge';
import { collectQuestions, parseObject } from '../components/surveyJson';
import { formatLocal, fromLocalInput, toLocalInput } from '../components/formatDate';
import { Countdown } from '../components/Countdown';
import { useUnsavedGuard } from '../components/useUnsavedGuard';

// The Creator is heavy: keep it out of the main bundle.
const loadCreatorPanel = () => import('../components/SurveyCreatorPanel');

const LEGAL_EDITABLE: RfiStatus[] = ['DRAFT', 'LEGAL_REVIEW', 'APPROVED'];
const OWNER_EDITABLE: RfiStatus[] = ['DRAFT', 'APPROVED'];
/** Files can only change while the RFI is drafted or reviewed (matches the server). */
const ATTACHMENT_EDITABLE: RfiStatus[] = ['DRAFT', 'LEGAL_REVIEW'];
export const REOPEN_WARNING =
  'This RFI is approved. Saving changes will send it back to Legal review and it must be approved again. Continue?';

export function RfiBuilder() {
  const { id = '' } = useParams();
  const { user } = useAuth();
  const qc = useQueryClient();
  const [draft, setDraft] = useState<object | null>(null);
  const [returnComment, setReturnComment] = useState('');
  const [localError, setLocalError] = useState<string | null>(null);
  const [bankCategory, setBankCategory] = useState('');
  const [promoted, setPromoted] = useState<string | null>(null);
  const [deadlineInput, setDeadlineInput] = useState<string | null>(null);

  const rfiQuery = useQuery({ queryKey: rfiKeys.detail(id), queryFn: () => getRfi(id) });
  const rfi = rfiQuery.data;
  const dirty = draft !== null;
  useUnsavedGuard(dirty);

  const serverJson = useMemo(() => parseObject(rfi?.surveyJson), [rfi?.surveyJson]);
  const questions = useMemo(() => collectQuestions(serverJson), [serverJson]);

  const update = (r: Rfi) => {
    qc.setQueryData(rfiKeys.detail(id), r);
    void qc.invalidateQueries({ queryKey: ['rfis', 'list'] });
    setDraft(null);
    setLocalError(null);
    setDeadlineInput(null);
  };

  const save = useMutation({
    mutationFn: (json: object) => saveSurvey(id, JSON.stringify(json)),
    onSuccess: update,
  });
  const flow = useMutation({
    mutationFn: (v: { action: WorkflowAction; comment?: string }) => runWorkflow(id, v.action, v.comment),
    onSuccess: (r) => {
      update(r);
      setReturnComment('');
    },
  });
  const deadline = useMutation({
    mutationFn: (v: { closeAt: string; extend: boolean }) =>
      v.extend ? extendDeadline(id, v.closeAt) : setDeadline(id, v.closeAt),
    onSuccess: update,
  });
  const promote = useMutation({
    mutationFn: (name: string) =>
      promoteQuestion(id, { questionName: name, category: bankCategory.trim() || undefined }),
    onSuccess: (_i, name) => setPromoted(name),
  });

  if (rfiQuery.isPending) return <p role="status">Loading…</p>;
  if (rfiQuery.error || !rfi) {
    return (
      <section>
        <ErrorAlert error={rfiQuery.error ?? new Error('RFI not found')} />
        <Link to="/rfis">Back to RFIs</Link>
      </section>
    );
  }

  const roles = user?.roles ?? [];
  const isLegal = roles.includes(LEGAL);
  const isOwner = roles.includes(SME) && user?.userId === rfi.createdBy;
  const canEdit =
    (isLegal && LEGAL_EDITABLE.includes(rfi.status)) || (isOwner && OWNER_EDITABLE.includes(rfi.status));
  const canPromote = isLegal || isOwner;
  const canEditAttachments = (isLegal || isOwner) && ATTACHMENT_EDITABLE.includes(rfi.status);
  const s = rfi.status;
  const can = {
    submit: isOwner && s === 'DRAFT',
    review: isLegal && s === 'LEGAL_REVIEW',
    publish: isOwner && s === 'APPROVED',
    close: isOwner && s === 'PUBLISHED',
  };

  const hasFutureDeadline = !!rfi.closeAt && new Date(rfi.closeAt).getTime() > Date.now();
  const canSetDeadline = (isOwner || isLegal) && LEGAL_EDITABLE.includes(s);
  const canExtend = isOwner && s === 'PUBLISHED';
  const deadlineValue = deadlineInput ?? toLocalInput(rfi.closeAt);
  const pickedDeadline = fromLocalInput(deadlineValue);
  const applyDeadline = () => {
    if (!pickedDeadline) {
      setLocalError('Choose a valid date and time for the deadline.');
      return;
    }
    setLocalError(null);
    deadline.mutate({ closeAt: pickedDeadline, extend: canExtend });
  };

  const onSave = () => {
    if (!draft) return;
    if (s === 'APPROVED' && !window.confirm(REOPEN_WARNING)) return;
    save.mutate(draft);
  };

  const run = (action: WorkflowAction) => {
    setLocalError(null);
    flow.mutate({ action });
  };

  const doReturn = () => {
    const comment = returnComment.trim();
    if (!comment) {
      setLocalError('A comment is required when returning an RFI.');
      return;
    }
    setLocalError(null);
    flow.mutate({ action: 'return', comment });
  };

  const busy = save.isPending || flow.isPending || deadline.isPending;
  const hasWorkflow = can.submit || can.review || can.publish || can.close;
  const error = localError ?? save.error ?? flow.error ?? deadline.error ?? promote.error;

  return (
    <section className="builder">
      <p>
        <Link to="/rfis">← RFIs</Link>
      </p>
      <h1>{rfi.title}</h1>
      <p>
        {rfi.rfiNumber} <StatusBadge status={s} />
      </p>
      {rfi.description && <p>{rfi.description}</p>}
      <p className="muted">
        Closes: {formatLocal(rfi.closeAt)} <Countdown closeAt={rfi.closeAt} />
      </p>
      {(canSetDeadline || canExtend) && (
        <div className="row">
          <label htmlFor="deadline-input">{canExtend ? 'New response deadline' : 'Response deadline'}</label>
          <input
            id="deadline-input"
            type="datetime-local"
            value={deadlineValue}
            onChange={(e) => setDeadlineInput(e.target.value)}
          />
          <button type="button" onClick={applyDeadline} disabled={busy || !deadlineValue}>
            {canExtend ? 'Extend deadline' : 'Set deadline'}
          </button>
          {canExtend && <span className="muted">Must be later than the current deadline.</span>}
        </div>
      )}
      {hasResponses(s) && roles.some((r) => STAFF.includes(r)) && (
        <p>
          <Link to={`/rfis/${rfi.id}/responses`}>View responses</Link>
        </p>
      )}

      {rfi.lastReturnComment && s === 'DRAFT' && (
        <div role="status" aria-label="Returned by Legal" className="banner">
          <strong>Returned by Legal:</strong> <span>{rfi.lastReturnComment}</span>
        </div>
      )}

      <ErrorAlert error={typeof error === 'string' ? new Error(error) : error} />

      <div className="toolbar">
        {canEdit && (
          <button type="button" onClick={onSave} disabled={!dirty || busy}>
            Save
          </button>
        )}
        {dirty && canEdit && <span className="muted">Unsaved changes</span>}
        {can.submit && (
          <button type="button" onClick={() => run('submit')} disabled={dirty || busy}>
            Submit for Legal review
          </button>
        )}
        {can.review && (
          <button type="button" onClick={() => run('approve')} disabled={dirty || busy}>
            Approve
          </button>
        )}
        {can.publish && (
          <button
            type="button"
            onClick={() => run('publish')}
            disabled={dirty || busy || !hasFutureDeadline}
            aria-describedby={hasFutureDeadline ? undefined : 'publish-hint'}
          >
            Publish
          </button>
        )}
        {can.close && (
          <button type="button" onClick={() => run('close')} disabled={busy}>
            Close RFI
          </button>
        )}
      </div>
      {can.publish && !hasFutureDeadline && (
        <p id="publish-hint" className="muted">
          Set a response deadline in the future before publishing.
        </p>
      )}
      {dirty && hasWorkflow && <p className="muted">Save your changes before changing the RFI&apos;s status.</p>}

      {can.review && (
        <div className="row">
          <label htmlFor="return-comment">Return comment</label>
          <textarea
            id="return-comment"
            value={returnComment}
            maxLength={4000}
            onChange={(e) => setReturnComment(e.target.value)}
          />
          <button type="button" onClick={doReturn} disabled={dirty || busy}>
            Return to SME
          </button>
        </div>
      )}

      <RetryableLazy
        load={loadCreatorPanel}
        label="The form designer"
        componentProps={{ json: draft ?? serverJson, readOnly: !canEdit, onChange: setDraft }}
      />

      {canPromote && questions.length > 0 && (
        <section aria-label="Questions" className="panel">
          <h2>Questions</h2>
          <div className="row">
            <label htmlFor="bank-category">Bank category (optional)</label>
            <input id="bank-category" value={bankCategory} onChange={(e) => setBankCategory(e.target.value)} />
          </div>
          {dirty && <p className="muted">Save your changes before adding questions to the bank.</p>}
          <ul>
            {questions.map((q) => (
              <li key={q.name} aria-label={q.name}>
                <span>{q.title}</span>{' '}
                <button
                  type="button"
                  aria-label={`Add to bank: ${q.name}`}
                  disabled={dirty || promote.isPending}
                  onClick={() => {
                    setPromoted(null);
                    promote.mutate(q.name);
                  }}
                >
                  Add to bank
                </button>
              </li>
            ))}
          </ul>
          {promoted && (
            <p role="status" aria-label="Bank update">
              Added &quot;{promoted}&quot; to the question bank.
            </p>
          )}
        </section>
      )}

      {canEdit && (
        <QuestionBankPicker
          rfiId={id}
          onAdded={update}
          blockedReason={dirty ? 'Save your changes before adding bank questions.' : undefined}
          confirmMessage={s === 'APPROVED' ? REOPEN_WARNING : undefined}
        />
      )}

      <AttachmentsPanel rfiId={id} canEdit={canEditAttachments} />

      {(s === 'PUBLISHED' || s === 'CLOSED') && (
        <AddendumPanel rfiId={id} rfiStatus={s} isOwner={isOwner} isLegal={isLegal} />
      )}

      {(s === 'PUBLISHED' || s === 'CLOSED') && (
        <ClarificationsPanel rfiId={id} rfiStatus={s} isOwner={isOwner} isLegal={isLegal} />
      )}

      <AuditTimeline rfiId={id} />
    </section>
  );
}
