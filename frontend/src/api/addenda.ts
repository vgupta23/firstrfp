import { api } from './client';
import type { AttachmentInfo } from './attachments';

export type AddendumStatus = 'DRAFT' | 'LEGAL_REVIEW' | 'PUBLISHED';

/** Staff view: every addendum with every field. Title and body are plain text, never markup. */
export interface Addendum {
  id: string;
  rfiId: string;
  number: number;
  title: string;
  body: string;
  newCloseAt: string | null;
  status: AddendumStatus;
  createdBy: string;
  returnComment: string | null;
  createdAt: string;
  submittedAt: string | null;
  publishedAt: string | null;
  publishedBy: string | null;
  attachments: AttachmentInfo[];
}

/** Vendor view: published content only. */
export interface VendorAddendum {
  number: number;
  title: string;
  body: string;
  newCloseAt: string | null;
  publishedAt: string;
  attachments: AttachmentInfo[];
}

export interface AddendumInput {
  title: string;
  body: string;
  /** ISO-8601 UTC instant, later than the RFI's current deadline. */
  newCloseAt?: string | null;
}

export const MAX_ADDENDUM_TITLE = 200;
export const MAX_ADDENDUM_BODY = 20000;
export const MAX_ADDENDUM_ATTACHMENTS = 10;

export const addendaKeys = {
  list: (rfiId: string) => ['rfis', 'addenda', rfiId] as const,
  /** The vendor projection of the same URL has a different shape, so it gets its own cache entry. */
  vendor: (rfiId: string) => ['vendor', 'addenda', rfiId] as const,
};

const seg = encodeURIComponent;
const post = (body: unknown): RequestInit => ({ method: 'POST', body: JSON.stringify(body) });

export const listAddenda = (rfiId: string) => api<Addendum[]>(`/api/rfis/${seg(rfiId)}/addenda`);
export const listVendorAddenda = (rfiId: string) => api<VendorAddendum[]>(`/api/rfis/${seg(rfiId)}/addenda`);
export const createAddendum = (rfiId: string, input: AddendumInput) =>
  api<Addendum>(`/api/rfis/${seg(rfiId)}/addenda`, post(input));
export const updateAddendum = (id: string, input: AddendumInput) =>
  api<Addendum>(`/api/addenda/${seg(id)}`, { method: 'PUT', body: JSON.stringify(input) });
export const submitAddendum = (id: string) => api<Addendum>(`/api/addenda/${seg(id)}/submit`, post({}));
export const approveAddendum = (id: string) => api<Addendum>(`/api/addenda/${seg(id)}/approve`, post({}));
export const returnAddendum = (id: string, comment: string) =>
  api<Addendum>(`/api/addenda/${seg(id)}/return`, post({ comment }));
export const deleteAddendum = (id: string) => api<void>(`/api/addenda/${seg(id)}`, { method: 'DELETE' });

export const uploadAddendumAttachment = (id: string, file: File) => {
  const f = new FormData();
  f.append('file', file);
  return api<AttachmentInfo>(`/api/addenda/${seg(id)}/attachments`, { method: 'POST', body: f });
};
export const deleteAddendumAttachment = (id: string, attachmentId: string) =>
  api<void>(`/api/addenda/${seg(id)}/attachments/${seg(attachmentId)}`, { method: 'DELETE' });
