import { api, apiBlob } from './client';

export interface AttachmentInfo {
  id: string;
  name: string;
  size: number;
  contentType: string;
  createdAt: string;
}

/** What the vendor upload endpoint returns; the file is referenced in answers as `attachment:<fileId>`. */
export interface UploadedFile {
  fileId: string;
  name: string;
  size: number;
  contentType: string;
}

export const attachmentKeys = {
  rfi: (rfiId: string) => ['rfis', 'attachments', rfiId] as const,
};

const seg = encodeURIComponent;

function form(file: File): FormData {
  const f = new FormData();
  f.append('file', file);
  return f;
}

export const listRfiAttachments = (rfiId: string) => api<AttachmentInfo[]>(`/api/rfis/${seg(rfiId)}/attachments`);
export const uploadRfiAttachment = (rfiId: string, file: File) =>
  api<AttachmentInfo>(`/api/rfis/${seg(rfiId)}/attachments`, { method: 'POST', body: form(file) });
export const deleteRfiAttachment = (rfiId: string, attachmentId: string) =>
  api<void>(`/api/rfis/${seg(rfiId)}/attachments/${seg(attachmentId)}`, { method: 'DELETE' });
export const uploadResponseFile = (rfiId: string, file: File) =>
  api<UploadedFile>(`/api/vendor/rfis/${seg(rfiId)}/response/attachments`, { method: 'POST', body: form(file) });
export const deleteResponseFile = (rfiId: string, fileId: string) =>
  api<void>(`/api/vendor/rfis/${seg(rfiId)}/response/attachments/${seg(fileId)}`, { method: 'DELETE' });
/** Authenticated download; the token travels in the header, never in a URL. */
export const downloadAttachment = (attachmentId: string) => apiBlob(`/api/attachments/${seg(attachmentId)}`);
