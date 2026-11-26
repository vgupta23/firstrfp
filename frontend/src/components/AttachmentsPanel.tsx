import { useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiError } from '../api/client';
import {
  attachmentKeys,
  deleteRfiAttachment,
  downloadAttachment,
  listRfiAttachments,
  uploadRfiAttachment,
  type AttachmentInfo,
} from '../api/attachments';
import { errorText } from './ErrorAlert';
import { formatSize } from './formatSize';
import { saveBlob } from './saveBlob';

export const MAX_ATTACHMENT_BYTES = 25 * 1024 * 1024;
export const MAX_ATTACHMENTS = 20;
const ACCEPT = '.pdf,.doc,.docx,.xls,.xlsx,.csv,.png,.jpg,.jpeg';
const ALLOWED_EXT = ACCEPT.split(',').map((e) => e.slice(1));

/** Client-side pre-check for a friendlier message; the server enforces the real rules. */
export function checkAttachment(file: File): string | null {
  const ext = file.name.includes('.') ? file.name.split('.').pop()!.toLowerCase() : '';
  if (!ALLOWED_EXT.includes(ext)) return 'Only PDF, DOC, DOCX, XLS, XLSX, CSV, PNG and JPG files are accepted.';
  if (file.size === 0) return 'The file is empty.';
  if (file.size > MAX_ATTACHMENT_BYTES) return 'The file is larger than 25 MB.';
  return null;
}

function uploadErrorText(e: unknown): string {
  if (e instanceof ApiError) {
    if (e.status === 413) return 'The file is larger than 25 MB.';
    if (e.status === 503) return e.curated ? e.message : 'File scanning is temporarily unavailable, please try again later';
    if (e.status === 409) return 'Attachments can no longer be changed for this RFI.';
    if (e.status === 400 || e.status === 403) return e.curated && e.message ? e.message : errorText(e);
  }
  return errorText(e);
}

interface Props {
  rfiId: string;
  /** Owner SME / Legal while the RFI is a draft or in review; everyone else gets a read-only list. */
  canEdit: boolean;
}

/** Reference documents attached to an RFI: listed for everyone who can see the RFI, editable by its authors. */
export function AttachmentsPanel({ rfiId, canEdit }: Props) {
  const qc = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const list = useQuery({ queryKey: attachmentKeys.rfi(rfiId), queryFn: () => listRfiAttachments(rfiId), retry: false });

  const refresh = () => qc.invalidateQueries({ queryKey: attachmentKeys.rfi(rfiId) });
  const upload = useMutation({
    mutationFn: (f: File) => uploadRfiAttachment(rfiId, f),
    onMutate: () => {
      setProblem(null);
      setNotice(null);
    },
    onSuccess: (a) => {
      setFile(null);
      if (input.current) input.current.value = '';
      setNotice(`Uploaded ${a.name}.`);
      void refresh();
    },
    onError: (e) => setProblem(uploadErrorText(e)),
  });
  const remove = useMutation({
    mutationFn: (a: AttachmentInfo) => deleteRfiAttachment(rfiId, a.id),
    onMutate: () => {
      setProblem(null);
      setNotice(null);
    },
    onSuccess: (_v, a) => {
      setNotice(`Deleted ${a.name}.`);
      void refresh();
    },
    onError: (e) => setProblem(uploadErrorText(e)),
  });
  const download = useMutation({
    mutationFn: async (a: AttachmentInfo) => saveBlob(await downloadAttachment(a.id), a.name),
    onMutate: () => setProblem(null),
    onError: (e) => setProblem(errorText(e)),
  });

  const items = list.data ?? [];
  const full = items.length >= MAX_ATTACHMENTS;

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!file) {
      setProblem('Choose a file to upload.');
      return;
    }
    const msg = checkAttachment(file);
    setProblem(msg);
    if (!msg) upload.mutate(file);
  };

  const confirmDelete = (a: AttachmentInfo) => {
    if (window.confirm(`Delete the attachment "${a.name}"?`)) remove.mutate(a);
  };

  return (
    <section className="panel" aria-label="Attachments">
      <h2>Attachments</h2>
      {list.isPending && <p role="status">Loading attachments…</p>}
      {list.error && (
        <p role="alert" className="error">
          {errorText(list.error)}
        </p>
      )}
      {list.data && items.length === 0 && <p className="muted">No attachments.</p>}
      {items.length > 0 && (
        <ul aria-label="Attached files">
          {items.map((a) => (
            <li key={a.id}>
              <button
                type="button"
                className="link"
                aria-label={`Download ${a.name}`}
                disabled={download.isPending}
                onClick={() => download.mutate(a)}
              >
                {a.name}
              </button>{' '}
              <span className="muted">({formatSize(a.size)})</span>
              {canEdit && (
                <>
                  {' '}
                  <button
                    type="button"
                    aria-label={`Delete ${a.name}`}
                    disabled={remove.isPending}
                    onClick={() => confirmDelete(a)}
                  >
                    Delete
                  </button>
                </>
              )}
            </li>
          ))}
        </ul>
      )}
      {canEdit && (
        <form onSubmit={submit} noValidate>
          <div className="field">
            <label htmlFor="attachment-file">
              Add a file (PDF, DOC, DOCX, XLS, XLSX, CSV, PNG or JPG, up to 25 MB; at most {MAX_ATTACHMENTS} files)
            </label>
            <input
              id="attachment-file"
              ref={input}
              type="file"
              accept={ACCEPT}
              disabled={full}
              onChange={(e) => {
                setFile(e.target.files?.[0] ?? null);
                setProblem(null);
              }}
            />
          </div>
          <button type="submit" disabled={upload.isPending || full}>
            {upload.isPending ? 'Scanning and uploading…' : 'Upload'}
          </button>
          {full && <p className="muted">This RFI already has the maximum number of attachments.</p>}
        </form>
      )}
      {problem && (
        <p role="alert" className="error">
          {problem}
        </p>
      )}
      {notice && <p role="status">{notice}</p>}
    </section>
  );
}
