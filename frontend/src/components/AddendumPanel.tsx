import { useEffect, useId, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  addendaKeys,
  approveAddendum,
  createAddendum,
  deleteAddendum,
  deleteAddendumAttachment,
  listAddenda,
  listVendorAddenda,
  MAX_ADDENDUM_ATTACHMENTS,
  MAX_ADDENDUM_BODY,
  MAX_ADDENDUM_TITLE,
  returnAddendum,
  submitAddendum,
  updateAddendum,
  uploadAddendumAttachment,
  type Addendum,
  type AddendumInput,
  type AddendumStatus,
  type VendorAddendum,
} from '../api/addenda';
import { downloadAttachment, type AttachmentInfo } from '../api/attachments';
import { rfiKeys, type RfiStatus } from '../api/rfis';
import { vendorKeys } from '../api/vendor';
import { checkAttachment } from './AttachmentsPanel';
import { errorText, ErrorAlert } from './ErrorAlert';
import { formatLocal, fromLocalInput, toLocalInput } from './formatDate';
import { formatSize } from './formatSize';
import { saveBlob } from './saveBlob';

/*
 * Addendum titles and bodies are plain text. They are only ever rendered as React text children (the body inside an
 * element styled with white-space: pre-wrap), never as markup.
 */

const STATUS_LABEL: Record<AddendumStatus, string> = {
  DRAFT: 'Draft',
  LEGAL_REVIEW: 'In Legal review',
  PUBLISHED: 'Published',
};

function useDownload(onError: (message: string) => void) {
  return useMutation({
    mutationFn: async (a: AttachmentInfo) => saveBlob(await downloadAttachment(a.id), a.name),
    onError: (e) => onError(errorText(e)),
  });
}

function FileLinks({
  files,
  onDownload,
  busy,
  onDelete,
}: {
  files: AttachmentInfo[];
  onDownload(a: AttachmentInfo): void;
  busy: boolean;
  onDelete?: (a: AttachmentInfo) => void;
}) {
  if (files.length === 0) return null;
  return (
    <ul aria-label="Addendum files">
      {files.map((a) => (
        <li key={a.id}>
          <button type="button" className="link" aria-label={`Download ${a.name}`} disabled={busy} onClick={() => onDownload(a)}>
            {a.name}
          </button>{' '}
          <span className="muted">({formatSize(a.size)})</span>
          {onDelete && (
            <>
              {' '}
              <button type="button" aria-label={`Delete ${a.name}`} disabled={busy} onClick={() => onDelete(a)}>
                Delete
              </button>
            </>
          )}
        </li>
      ))}
    </ul>
  );
}

// ---- staff

interface FormProps {
  initial?: Addendum;
  submitLabel: string;
  pending: boolean;
  error: unknown;
  onSubmit(input: AddendumInput): void;
  onCancel?: () => void;
}

function AddendumForm({ initial, submitLabel, pending, error, onSubmit, onCancel }: FormProps) {
  const uid = useId();
  const [title, setTitle] = useState(initial?.title ?? '');
  const [body, setBody] = useState(initial?.body ?? '');
  const [deadline, setDeadline] = useState(toLocalInput(initial?.newCloseAt));
  const [problem, setProblem] = useState<string | null>(null);

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!title.trim() || !body.trim()) {
      setProblem('Title and text are required.');
      return;
    }
    const iso = fromLocalInput(deadline);
    if (deadline && !iso) {
      setProblem('Enter a valid deadline.');
      return;
    }
    setProblem(null);
    onSubmit({ title: title.trim(), body, newCloseAt: iso });
  };

  return (
    <form onSubmit={submit} noValidate>
      <div className="field">
        <label htmlFor={`${uid}-t`}>Title</label>
        <input id={`${uid}-t`} value={title} maxLength={MAX_ADDENDUM_TITLE} onChange={(e) => setTitle(e.target.value)} />
      </div>
      <div className="field">
        <label htmlFor={`${uid}-b`}>Text</label>
        <textarea
          id={`${uid}-b`}
          rows={6}
          value={body}
          maxLength={MAX_ADDENDUM_BODY}
          onChange={(e) => setBody(e.target.value)}
        />
        <span className="muted">Plain text only; line breaks are kept.</span>
      </div>
      <div className="field">
        <label htmlFor={`${uid}-d`}>New response deadline (optional)</label>
        <input id={`${uid}-d`} type="datetime-local" value={deadline} onChange={(e) => setDeadline(e.target.value)} />
      </div>
      <div className="row">
        <button type="submit" disabled={pending}>
          {submitLabel}
        </button>
        {onCancel && (
          <button type="button" disabled={pending} onClick={onCancel}>
            Cancel
          </button>
        )}
      </div>
      {problem && (
        <p role="alert" className="error">
          {problem}
        </p>
      )}
      {!problem && !!error && <ErrorAlert error={error} />}
    </form>
  );
}

interface ItemProps {
  a: Addendum;
  isOwner: boolean;
  isLegal: boolean;
  onChanged(refreshRfi: boolean): void;
  editing: boolean;
  setEditing(id: string | null): void;
}

function AddendumItem({ a, isOwner, isLegal, onChanged, editing, setEditing }: ItemProps) {
  const [problem, setProblem] = useState<string | null>(null);
  const [comment, setComment] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const fileInput = useRef<HTMLInputElement>(null);
  const uid = useId();
  const fail = (e: unknown) => setProblem(errorText(e));
  const start = () => setProblem(null);

  const update = useMutation({
    mutationFn: (input: AddendumInput) => updateAddendum(a.id, input),
    onMutate: start,
    onSuccess: () => {
      setEditing(null);
      onChanged(false);
    },
  });
  const submit = useMutation({
    mutationFn: () => submitAddendum(a.id),
    onMutate: start,
    onSuccess: () => onChanged(false),
    onError: fail,
  });
  const remove = useMutation({
    mutationFn: () => deleteAddendum(a.id),
    onMutate: start,
    onSuccess: () => onChanged(false),
    onError: fail,
  });
  const approve = useMutation({
    mutationFn: () => approveAddendum(a.id),
    onMutate: start,
    onSuccess: () => onChanged(true),
    onError: fail,
  });
  const giveBack = useMutation({
    mutationFn: () => returnAddendum(a.id, comment.trim()),
    onMutate: start,
    onSuccess: () => {
      setComment('');
      onChanged(false);
    },
    onError: fail,
  });
  const upload = useMutation({
    mutationFn: (f: File) => uploadAddendumAttachment(a.id, f),
    onMutate: start,
    onSuccess: () => {
      setFile(null);
      if (fileInput.current) fileInput.current.value = '';
      onChanged(false);
    },
    onError: fail,
  });
  const removeFile = useMutation({
    mutationFn: (f: AttachmentInfo) => deleteAddendumAttachment(a.id, f.id),
    onMutate: start,
    onSuccess: () => onChanged(false),
    onError: fail,
  });
  const download = useDownload(setProblem);

  const draftOwner = isOwner && a.status === 'DRAFT';
  const reviewer = isLegal && a.status === 'LEGAL_REVIEW';
  const busy = submit.isPending || remove.isPending || approve.isPending || giveBack.isPending || update.isPending;
  const full = a.attachments.length >= MAX_ADDENDUM_ATTACHMENTS;

  const onUpload = (e: React.FormEvent) => {
    e.preventDefault();
    if (!file) return setProblem('Choose a file to upload.');
    const msg = checkAttachment(file);
    if (msg) return setProblem(msg);
    upload.mutate(file);
  };
  const onReturn = () => {
    if (!comment.trim()) return setProblem('A comment is required.');
    giveBack.mutate();
  };

  return (
    <li className="panel addendum">
      <h3>
        Addendum {a.number}: {a.title}
      </h3>
      <p className="muted">
        <span className={`chip${a.status === 'LEGAL_REVIEW' ? ' chip-pending' : ''}`}>{STATUS_LABEL[a.status]}</span>
        {a.publishedAt && (
          <>
            {' '}
            · Published <time>{formatLocal(a.publishedAt)}</time>
          </>
        )}
      </p>
      {editing ? (
        <AddendumForm
          initial={a}
          submitLabel="Save changes"
          pending={update.isPending}
          error={update.error}
          onSubmit={(input) => update.mutate(input)}
          onCancel={() => setEditing(null)}
        />
      ) : (
        <>
          <div className="addendum-body">{a.body}</div>
          {a.newCloseAt && <p>New response deadline: {formatLocal(a.newCloseAt)}</p>}
        </>
      )}
      {a.status === 'DRAFT' && a.returnComment && (
        <p className="banner">Returned by Legal: {a.returnComment}</p>
      )}
      <FileLinks
        files={a.attachments}
        busy={download.isPending || removeFile.isPending}
        onDownload={(f) => download.mutate(f)}
        onDelete={
          draftOwner
            ? (f) => {
                if (window.confirm(`Delete the attachment "${f.name}"?`)) removeFile.mutate(f);
              }
            : undefined
        }
      />
      {draftOwner && (
        <form onSubmit={onUpload} noValidate>
          <div className="field">
            <label htmlFor={`${uid}-f`}>Add a file to addendum {a.number}</label>
            <input
              id={`${uid}-f`}
              ref={fileInput}
              type="file"
              disabled={full}
              onChange={(e) => {
                setFile(e.target.files?.[0] ?? null);
                setProblem(null);
              }}
            />
          </div>
          <button type="submit" disabled={upload.isPending || full} aria-label={`Upload to addendum ${a.number}`}>
            {upload.isPending ? 'Scanning and uploading…' : 'Upload'}
          </button>
          {full && <p className="muted">At most {MAX_ADDENDUM_ATTACHMENTS} files per addendum.</p>}
        </form>
      )}
      {draftOwner && !editing && (
        <div className="row">
          <button type="button" aria-label={`Edit addendum ${a.number}`} disabled={busy} onClick={() => setEditing(a.id)}>
            Edit
          </button>
          <button type="button" disabled={busy} onClick={() => submit.mutate()}>
            Submit for Legal review
          </button>
          <button
            type="button"
            disabled={busy}
            onClick={() => {
              if (window.confirm(`Delete draft addendum ${a.number}?`)) remove.mutate();
            }}
          >
            Delete draft
          </button>
        </div>
      )}
      {reviewer && (
        <div>
          <div className="field">
            <label htmlFor={`${uid}-c`}>Comment for the author (required to return)</label>
            <textarea id={`${uid}-c`} rows={3} maxLength={4000} value={comment} onChange={(e) => setComment(e.target.value)} />
          </div>
          <div className="row">
            <button
              type="button"
              aria-label={`Approve addendum ${a.number}`}
              disabled={busy}
              onClick={() => {
                if (
                  window.confirm(
                    `Approve addendum ${a.number}? It is published immediately and every qualified vendor is emailed.`,
                  )
                ) {
                  approve.mutate();
                }
              }}
            >
              Approve
            </button>
            <button type="button" aria-label={`Return addendum ${a.number}`} disabled={busy} onClick={onReturn}>
              Return
            </button>
          </div>
        </div>
      )}
      {problem && (
        <p role="alert" className="error">
          {problem}
        </p>
      )}
    </li>
  );
}

interface PanelProps {
  rfiId: string;
  rfiStatus: RfiStatus;
  isOwner: boolean;
  isLegal: boolean;
}

/** Staff view of an RFI's addenda: the owning SME authors and submits, Legal approves or returns. */
export function AddendumPanel({ rfiId, rfiStatus, isOwner, isLegal }: PanelProps) {
  const qc = useQueryClient();
  const [editing, setEditing] = useState<string | null>(null);
  const list = useQuery({ queryKey: addendaKeys.list(rfiId), queryFn: () => listAddenda(rfiId), retry: false });
  const canCreate = isOwner && rfiStatus === 'PUBLISHED';

  const changed = (refreshRfi: boolean) => {
    void qc.invalidateQueries({ queryKey: addendaKeys.list(rfiId) });
    if (refreshRfi) {
      // an approved addendum may have moved the deadline
      void qc.invalidateQueries({ queryKey: rfiKeys.detail(rfiId) });
      void qc.invalidateQueries({ queryKey: rfiKeys.history(rfiId) });
    }
  };
  const create = useMutation({
    mutationFn: (input: AddendumInput) => createAddendum(rfiId, input),
    onSuccess: () => changed(false),
  });

  const items = list.data ?? [];
  return (
    <section className="panel" aria-label="Addenda">
      <h2>Addenda</h2>
      {list.isPending && <p role="status">Loading addenda…</p>}
      {list.error && <ErrorAlert error={list.error} />}
      {list.data && items.length === 0 && <p className="muted">No addenda.</p>}
      {items.length > 0 && (
        <ul className="plain">
          {items.map((a) => (
            <AddendumItem
              key={a.id}
              a={a}
              isOwner={isOwner}
              isLegal={isLegal}
              onChanged={changed}
              editing={editing === a.id}
              setEditing={setEditing}
            />
          ))}
        </ul>
      )}
      {canCreate && editing === null && (
        <>
          <h3>New addendum</h3>
          <AddendumForm
            key={items.length}
            submitLabel="Create addendum"
            pending={create.isPending}
            error={create.error}
            onSubmit={(input) => create.mutate(input)}
          />
        </>
      )}
    </section>
  );
}

// ---- vendor

/** Read-only list of published addenda, newest first, with a notice so vendors do not miss them. */
export function VendorAddenda({ rfiId, closeAt }: { rfiId: string; closeAt: string | null }) {
  const qc = useQueryClient();
  const list = useQuery({ queryKey: addendaKeys.vendor(rfiId), queryFn: () => listVendorAddenda(rfiId), retry: false });
  const [problem, setProblem] = useState<string | null>(null);
  const download = useDownload(setProblem);
  const items: VendorAddendum[] = [...(list.data ?? [])].sort((x, y) => y.number - x.number);

  const latest = items.reduce<string | null>(
    (best, a) => (a.newCloseAt && (!best || Date.parse(a.newCloseAt) > Date.parse(best)) ? a.newCloseAt : best),
    null,
  );
  useEffect(() => {
    // the page's deadline is stale when a published addendum moved it later: refetch the RFI
    if (latest && (!closeAt || Date.parse(latest) > Date.parse(closeAt))) {
      void qc.invalidateQueries({ queryKey: vendorKeys.rfi(rfiId) });
    }
  }, [latest, closeAt, rfiId, qc]);

  if (list.error || items.length === 0) return null; // addenda are supplementary; the response page must keep working
  return (
    <section className="panel" aria-label="Addenda">
      <h2>Addenda</h2>
      <p role="status" className="banner">
        {items.length} {items.length === 1 ? 'addendum' : 'addenda'} published
      </p>
      <ul className="plain">
        {items.map((a) => (
          <li key={a.number} className="addendum">
            <h3>
              Addendum {a.number}: {a.title}
            </h3>
            <p className="muted">
              Published <time>{formatLocal(a.publishedAt)}</time>
            </p>
            <div className="addendum-body">{a.body}</div>
            {a.newCloseAt && <p>New response deadline: {formatLocal(a.newCloseAt)}</p>}
            <FileLinks files={a.attachments} busy={download.isPending} onDownload={(f) => download.mutate(f)} />
          </li>
        ))}
      </ul>
      {problem && (
        <p role="alert" className="error">
          {problem}
        </p>
      )}
    </section>
  );
}
