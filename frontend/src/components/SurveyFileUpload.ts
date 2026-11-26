import type { Model, QuestionFileModel } from 'survey-core';
import { downloadAttachment, uploadResponseFile, type UploadedFile } from '../api/attachments';
import { errorText } from './ErrorAlert';

/** File answers are stored as `{name, type, content: "attachment:<fileId>"}`: never file bytes, never a token. */
const REF = /^attachment:([0-9a-fA-F-]{36})$/;
export const MAX_RESPONSE_FILE_BYTES = 25 * 1024 * 1024;

export interface FileHandlerOptions {
  /** Uploads one file for the vendor's response (default: the response-attachment endpoint of this RFI). */
  upload?: (file: File) => Promise<UploadedFile>;
  /** Fetches an attachment through the authenticated client (default: apiBlob). */
  download?: (fileId: string) => Promise<Blob>;
  rfiId?: string;
}

/**
 * Wires a model built with createSafeModel to the attachment API:
 * - onUploadFiles POSTs each file and answers `attachment:<id>` (the bytes are never kept in the survey data);
 * - onDownloadFile fetches the file with the bearer token and hands SurveyJS a blob URL.
 * File questions are forced to storeDataAsText=false so SurveyJS cannot embed base64 data into the answers.
 * Returns a cleanup that revokes the blob URLs.
 */
export function installFileHandlers(model: Model, opts: FileHandlerOptions): () => void {
  const upload = opts.upload ?? ((f: File) => uploadResponseFile(opts.rfiId ?? '', f));
  const download = opts.download ?? downloadAttachment;
  const urls = new Map<string, string>();

  for (const q of model.getAllQuestions(false, false, true)) {
    if (q.getType() === 'file') {
      const f = q as QuestionFileModel;
      f.storeDataAsText = false;
      f.maxSize = MAX_RESPONSE_FILE_BYTES;
    }
  }

  model.onUploadFiles.add((_sender, options) => {
    void (async () => {
      try {
        const done: { file: File; content: string }[] = [];
        for (const file of options.files) {
          const up = await upload(file);
          done.push({ file, content: `attachment:${up.fileId}` });
        }
        options.callback('success', done);
      } catch (e) {
        options.callback('error', errorText(e));
      }
    })();
  });

  model.onDownloadFile.add((_sender, options) => {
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
  });

  return () => {
    urls.forEach((u) => URL.revokeObjectURL(u));
    urls.clear();
  };
}
