import type { Model, QuestionFileModel } from 'survey-core';
import { deleteResponseFile, downloadAttachment, uploadResponseFile, type UploadedFile } from '../api/attachments';
import { errorText } from './ErrorAlert';

/** File answers are stored as `{name, type, content: "attachment:<fileId>"}`: never file bytes, never a token. */
const REF = /^attachment:([0-9a-fA-F-]{36})$/;
const REF_ANYWHERE = /attachment:([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})/g;
export const MAX_RESPONSE_FILE_BYTES = 25 * 1024 * 1024;

export interface FileHandlerOptions {
  /** Uploads one file for the vendor's response (default: the response-attachment endpoint of this RFI). */
  upload?: (file: File) => Promise<UploadedFile>;
  /** Fetches an attachment through the authenticated client (default: apiBlob). */
  download?: (fileId: string) => Promise<Blob>;
  /** Deletes an uploaded file that no saved response refers to (default: the vendor delete endpoint). */
  remove?: (fileId: string) => Promise<void>;
  rfiId?: string;
  /** The vendor's saved DRAFT answers (JSON text); files they refer to are only deleted after the next save. */
  savedAnswersJson?: string;
  /** The last SUBMITTED answers; a file they refer to is never deleted by cleanup. */
  submittedAnswersJson?: string | null;
}

export interface FileHandlers {
  /** Removes every handler this install added and revokes the blob URLs. Safe to call once per install. */
  dispose(): void;
  /**
   * Call after each successful DRAFT save (or submit): deletes files the vendor removed that neither the saved draft
   * nor the submitted answers refer to.
   */
  afterSave(savedAnswersJson: string, submittedAnswersJson?: string | null): void;
}

function referencedIds(json: string): Set<string> {
  return new Set([...json.matchAll(REF_ANYWHERE)].map((m) => m[1].toLowerCase()));
}

/**
 * Wires a model built with createSafeModel to the attachment API:
 * - onUploadFiles POSTs each file and answers `attachment:<id>` (the bytes are never kept in the survey data);
 * - onDownloadFile fetches the file with the bearer token and hands SurveyJS a blob URL;
 * - onClearFiles (the file question's remove action) deletes files that were never saved right away, and files the
 *   saved response still refers to after the next successful save (afterSave).
 * File questions are forced to storeDataAsText=false so SurveyJS cannot embed base64 data into the answers.
 * dispose() removes exactly the handlers added here, so installing again on the same model (React StrictMode,
 * a changed rfiId) never makes a file upload twice.
 */
export function installFileHandlers(model: Model, opts: FileHandlerOptions): FileHandlers {
  const withRfi = opts.rfiId !== undefined;
  const upload = opts.upload ?? ((f: File) => uploadResponseFile(opts.rfiId ?? '', f));
  const download = opts.download ?? downloadAttachment;
  const remove = opts.remove ?? ((id: string) => deleteResponseFile(opts.rfiId ?? '', id));
  const urls = new Map<string, string>();
  let savedIds = referencedIds(`${opts.savedAnswersJson ?? ''} ${opts.submittedAnswersJson ?? ''}`);
  const pendingDrop = new Set<string>();

  for (const q of model.getAllQuestions(false, false, true)) {
    if (q.getType() === 'file') {
      const f = q as QuestionFileModel;
      f.storeDataAsText = false;
      f.maxSize = f.maxSize > 0 ? Math.min(f.maxSize, MAX_RESPONSE_FILE_BYTES) : MAX_RESPONSE_FILE_BYTES;
    }
  }

  const currentIds = () => referencedIds(JSON.stringify(model.data));
  const dropQuietly = (id: string) => {
    // a failure (already gone, still referenced) leaves at worst an unreferenced file on the server
    void Promise.resolve()
      .then(() => remove(id))
      .catch(() => undefined);
  };

  const onUpload: Parameters<typeof model.onUploadFiles.add>[0] = (_sender, options) => {
    void (async () => {
      const done: { file: File; content: string }[] = [];
      try {
        for (const file of options.files) {
          const up = await upload(file);
          done.push({ file, content: `attachment:${up.fileId}` });
        }
        options.callback(done);
      } catch (e) {
        options.callback(done, [errorText(e)]);
      }
    })();
  };

  const onDownload: Parameters<typeof model.onDownloadFile.add>[0] = (_sender, options) => {
    const content = typeof options.content === 'string' ? options.content : '';
    const m = REF.exec(content);
    if (!m) {
      // never follow arbitrary URLs or data: URLs found in stored answers
      options.callback('error');
      return;
    }
    const cached = urls.get(m[1]);
    if (cached) {
      options.callback('success', cached);
      return;
    }
    void (async () => {
      try {
        const url = URL.createObjectURL(await download(m[1]));
        urls.set(m[1], url);
        options.callback('success', url);
      } catch {
        options.callback('error');
      }
    })();
  };

  const onClear: Parameters<typeof model.onClearFiles.add>[0] = (_sender, options) => {
    const value: { name?: string; content?: unknown }[] = Array.isArray(options.value) ? options.value : [];
    const removed =
      options.fileName == null ? value : value.filter((f) => f.name === options.fileName).slice(0, 1);
    for (const f of removed) {
      const m = typeof f.content === 'string' ? REF.exec(f.content) : null;
      if (!m) continue;
      const id = m[1].toLowerCase();
      if (savedIds.has(id)) pendingDrop.add(id);
      else dropQuietly(id);
    }
    options.callback('success', options.value);
  };

  model.onDownloadFile.add(onDownload);
  if (opts.upload || withRfi) model.onUploadFiles.add(onUpload);
  if (opts.remove || withRfi) model.onClearFiles.add(onClear);

  return {
    dispose() {
      model.onUploadFiles.remove(onUpload);
      model.onDownloadFile.remove(onDownload);
      model.onClearFiles.remove(onClear);
      urls.forEach((u) => URL.revokeObjectURL(u));
      urls.clear();
    },
    afterSave(savedAnswersJson: string, submittedAnswersJson?: string | null) {
      savedIds = referencedIds(`${savedAnswersJson} ${submittedAnswersJson ?? ''}`);
      const live = currentIds();
      for (const id of [...pendingDrop]) {
        if (!savedIds.has(id) && !live.has(id)) {
          pendingDrop.delete(id);
          dropQuietly(id);
        }
      }
    },
  };
}
