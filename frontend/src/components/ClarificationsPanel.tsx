import { useId, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  answerClarification,
  askClarification,
  clarificationKeys,
  listStaffClarifications,
  listVendorClarifications,
  MAX_ANSWER,
  MAX_PUBLIC_QUESTION,
  MAX_QUESTION,
  MAX_QUESTIONS_PER_VENDOR,
  MAX_REASON,
  unpublishClarification,
  type ClarificationStatus,
  type OwnClarificationStatus,
  type StaffClarification,
} from '../api/clarifications';
import type { RfiStatus } from '../api/rfis';
import { ErrorAlert, errorText } from './ErrorAlert';
import { formatLocal } from './formatDate';

/*
 * Every clarification text (questions, answers, reasons) is plain text. It is only ever rendered as React text
 * children inside an element styled with white-space: pre-wrap, never as markup.
 */

const STATUS_LABEL: Record<ClarificationStatus, string> = {
  OPEN: 'Open',
  ANSWERED: 'Answered',
  UNPUBLISHED: 'Unpublished',
};

const OWN_STATUS_LABEL: Record<OwnClarificationStatus, string> = {
  PENDING: 'Pending',
  ANSWERED: 'Answered',
  WITHDRAWN_BY_STAFF: 'Withdrawn by staff',
};

// ---- staff

function AnswerForm({
  c,
  onDone,
  onCancel,
}: {
  c: StaffClarification;
  onDone(): void;
  onCancel(): void;
}) {
  const uid = useId();
  const [pub, setPub] = useState(c.publicQuestionText ?? c.questionText);
  const [answer, setAnswer] = useState(c.answerText ?? '');
  const [problem, setProblem] = useState<string | null>(null);
  const save = useMutation({
    mutationFn: () => answerClarification(c.id, pub.trim(), answer.trim()),
    onSuccess: onDone,
  });
  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!pub.trim() || !answer.trim()) {
      setProblem('The public question and the answer are required.');
      return;
    }
    setProblem(null);
    save.mutate();
  };
  return (
    <form onSubmit={submit} noValidate>
      <div className="field">
        <label htmlFor={`${uid}-p`}>Public question text</label>
        <textarea
          id={`${uid}-p`}
          rows={3}
          value={pub}
          maxLength={MAX_PUBLIC_QUESTION}
          onChange={(e) => setPub(e.target.value)}
        />
        <span className="muted">
          This is what every vendor sees. Remove any identifying details (names, company, project specifics) before
          publishing.
        </span>
      </div>
      <div className="field">
        <label htmlFor={`${uid}-a`}>Answer</label>
        <textarea id={`${uid}-a`} rows={5} value={answer} maxLength={MAX_ANSWER} onChange={(e) => setAnswer(e.target.value)} />
        <span className="muted">Plain text only; line breaks are kept. Publishing is immediate.</span>
      </div>
      <div className="row">
        <button type="submit" disabled={save.isPending}>
          Publish answer
        </button>
        <button type="button" disabled={save.isPending} onClick={onCancel}>
          Cancel
        </button>
      </div>
      {problem && (
        <p role="alert" className="error">
          {problem}
        </p>
      )}
      {!problem && <ErrorAlert error={save.error} />}
    </form>
  );
}

function UnpublishForm({ c, onDone, onCancel }: { c: StaffClarification; onDone(): void; onCancel(): void }) {
  const uid = useId();
  const [reason, setReason] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const save = useMutation({ mutationFn: () => unpublishClarification(c.id, reason.trim()), onSuccess: onDone });
  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!reason.trim()) {
      setProblem('A reason is required.');
      return;
    }
    setProblem(null);
    save.mutate();
  };
  return (
    <form onSubmit={submit} noValidate>
      <div className="field">
        <label htmlFor={`${uid}-r`}>Reason</label>
        <textarea id={`${uid}-r`} rows={2} value={reason} maxLength={MAX_REASON} onChange={(e) => setReason(e.target.value)} />
      </div>
      <div className="row">
        <button type="submit" disabled={save.isPending}>
          Confirm unpublish
        </button>
        <button type="button" disabled={save.isPending} onClick={onCancel}>
          Cancel
        </button>
      </div>
      {problem && (
        <p role="alert" className="error">
          {problem}
        </p>
      )}
      {!problem && <ErrorAlert error={save.error} />}
    </form>
  );
}

interface PanelProps {
  rfiId: string;
  rfiStatus: RfiStatus;
  isOwner: boolean;
  isLegal: boolean;
}

/**
 * Staff view of an RFI's clarification questions: everyone sees the asker and the original text; the owning SME
 * answers (publishing immediately, with an anonymised public question), Legal unpublishes with a reason.
 */
export function ClarificationsPanel({ rfiId, rfiStatus, isOwner, isLegal }: PanelProps) {
  const qc = useQueryClient();
  const list = useQuery({
    queryKey: clarificationKeys.staff(rfiId),
    queryFn: () => listStaffClarifications(rfiId),
    retry: false,
  });
  const [mode, setMode] = useState<{ id: string; kind: 'answer' | 'unpublish' } | null>(null);
  const live = rfiStatus === 'PUBLISHED' || rfiStatus === 'CLOSED';
  const done = () => {
    setMode(null);
    void qc.invalidateQueries({ queryKey: clarificationKeys.staff(rfiId) });
    void qc.invalidateQueries({ queryKey: clarificationKeys.vendor(rfiId) });
  };
  const items = list.data ?? [];
  return (
    <section className="panel" aria-label="Clarifications">
      <h2>Clarifications</h2>
      <ErrorAlert error={list.error} />
      {list.data && items.length === 0 && <p className="muted">No vendor questions yet.</p>}
      <ul className="plain">
        {items.map((c, index) => {
          const active = mode?.id === c.id ? mode.kind : null;
          const canAnswer = isOwner && live;
          const canUnpublish = isLegal && live && c.status === 'ANSWERED';
          return (
            <li key={c.id} className="addendum">
              <p>
                <span className={`chip chip-${c.status.toLowerCase()}`}>{STATUS_LABEL[c.status]}</span>{' '}
                <strong>{c.askedByVendorLegalName ?? 'Unknown vendor'}</strong>{' '}
                <span className="muted">
                  asked <time>{formatLocal(c.askedAt)}</time>
                </span>
              </p>
              <h3>Original question</h3>
              <div className="addendum-body">{c.questionText}</div>
              {c.status !== 'OPEN' && c.publicQuestionText !== null && (
                <>
                  <h3>{c.status === 'ANSWERED' ? 'Published question' : 'Last published question'}</h3>
                  <div className="addendum-body">{c.publicQuestionText}</div>
                  <h3>Answer</h3>
                  <div className="addendum-body">{c.answerText}</div>
                  {c.answeredAt && (
                    <p className="muted">
                      Answered <time>{formatLocal(c.answeredAt)}</time>
                    </p>
                  )}
                </>
              )}
              {c.status === 'UNPUBLISHED' && c.unpublishedAt && (
                <p className="muted">
                  Unpublished <time>{formatLocal(c.unpublishedAt)}</time>; hidden from vendors.
                </p>
              )}
              {active === 'answer' && <AnswerForm c={c} onDone={done} onCancel={() => setMode(null)} />}
              {active === 'unpublish' && <UnpublishForm c={c} onDone={done} onCancel={() => setMode(null)} />}
              {!active && (canAnswer || canUnpublish) && (
                <div className="row">
                  {canAnswer && (
                    <button
                      type="button"
                      aria-label={`${c.status === 'ANSWERED' ? 'Edit answer' : 'Answer clarification'} ${index + 1}`}
                      onClick={() => setMode({ id: c.id, kind: 'answer' })}
                    >
                      {c.status === 'ANSWERED' ? 'Edit answer' : c.status === 'UNPUBLISHED' ? 'Re-answer' : 'Answer'}
                    </button>
                  )}
                  {canUnpublish && (
                    <button
                      type="button"
                      aria-label={`Unpublish clarification ${index + 1}`}
                      onClick={() => setMode({ id: c.id, kind: 'unpublish' })}
                    >
                      Unpublish
                    </button>
                  )}
                </div>
              )}
            </li>
          );
        })}
      </ul>
    </section>
  );
}

// ---- vendor

/** The vendor's "Clarifications" section on the respond page: ask, own questions with status, published Q&A. */
export function VendorClarificationsSection({ rfiId, readOnly }: { rfiId: string; readOnly: boolean }) {
  const qc = useQueryClient();
  const uid = useId();
  const list = useQuery({
    queryKey: clarificationKeys.vendor(rfiId),
    queryFn: () => listVendorClarifications(rfiId),
    retry: false,
  });
  const [question, setQuestion] = useState('');
  const ask = useMutation({
    mutationFn: (q: string) => askClarification(rfiId, q),
    onSuccess: () => {
      setQuestion('');
      void qc.invalidateQueries({ queryKey: clarificationKeys.vendor(rfiId) });
    },
  });
  if (list.error) return null; // supplementary: the response page must keep working
  if (!list.data) return null;
  const { published, mine } = list.data;
  const limitReached = mine.length >= MAX_QUESTIONS_PER_VENDOR;
  const disabled = readOnly || limitReached;
  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    if (disabled || !question.trim()) return;
    ask.mutate(question.trim());
  };
  return (
    <section className="panel" aria-label="Clarifications">
      <h2>Clarifications</h2>
      <form onSubmit={submit} noValidate>
        <div className="field">
          <label htmlFor={`${uid}-q`}>Your question</label>
          <textarea
            id={`${uid}-q`}
            rows={4}
            value={question}
            maxLength={MAX_QUESTION}
            disabled={disabled}
            onChange={(e) => setQuestion(e.target.value)}
          />
          <span className="muted">
            {question.length} / {MAX_QUESTION}
          </span>
        </div>
        <p className="muted">
          Do not include confidential information. Answers are published to all qualified vendors without your name.
        </p>
        <button type="submit" disabled={disabled || ask.isPending}>
          Ask question
        </button>
        {readOnly && <p className="banner">This RFI is no longer accepting questions.</p>}
        {!readOnly && limitReached && (
          <p className="banner">You have reached the limit of {MAX_QUESTIONS_PER_VENDOR} questions for this RFI.</p>
        )}
        {ask.error && (
          <p role="alert" className="error">
            {errorText(ask.error)}
          </p>
        )}
      </form>

      {mine.length > 0 && (
        <>
          <h3>Your questions</h3>
          <ul className="plain" aria-label="Your questions">
            {mine.map((m, i) => (
              <li key={`${m.askedAt}-${i}`} className="addendum">
                <p>
                  <span className={`chip chip-${m.status.toLowerCase()}`}>{OWN_STATUS_LABEL[m.status]}</span>{' '}
                  <span className="muted">
                    <time>{formatLocal(m.askedAt)}</time>
                  </span>
                </p>
                <div className="addendum-body">{m.questionText}</div>
              </li>
            ))}
          </ul>
        </>
      )}

      <h3>Published questions and answers</h3>
      {published.length === 0 ? (
        <p className="muted">No published questions yet.</p>
      ) : (
        <ul className="plain" aria-label="Published questions and answers">
          {published.map((p, i) => (
            <li key={`${p.answeredAt}-${i}`} className="addendum">
              <p className="muted">
                Published <time>{formatLocal(p.answeredAt)}</time>
              </p>
              <h4>Question</h4>
              <div className="addendum-body">{p.publicQuestionText}</div>
              <h4>Answer</h4>
              <div className="addendum-body">{p.answerText}</div>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
