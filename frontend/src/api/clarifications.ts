import { api } from './client';

export type ClarificationStatus = 'OPEN' | 'ANSWERED' | 'UNPUBLISHED';

/** Staff view: everything, including the asker and the original question. All text is plain text. */
export interface StaffClarification {
  id: string;
  rfiId: string;
  askedByVendorId: string;
  askedByVendorLegalName: string | null;
  questionText: string;
  publicQuestionText: string | null;
  answerText: string | null;
  status: ClarificationStatus;
  askedAt: string;
  answeredAt: string | null;
  lastEditedAt: string | null;
  answeredBy: string | null;
  unpublishedAt: string | null;
  unpublishedBy: string | null;
}

export interface PublishedClarification {
  publicQuestionText: string;
  answerText: string;
  answeredAt: string;
}

export type OwnClarificationStatus = 'PENDING' | 'ANSWERED' | 'WITHDRAWN_BY_STAFF';

export interface OwnClarification {
  questionText: string;
  status: OwnClarificationStatus;
  askedAt: string;
}

export interface VendorClarifications {
  published: PublishedClarification[];
  mine: OwnClarification[];
}

export const MAX_QUESTION = 2000;
export const MAX_PUBLIC_QUESTION = 2000;
export const MAX_ANSWER = 10000;
export const MAX_REASON = 1000;
export const MAX_QUESTIONS_PER_VENDOR = 20;

export const clarificationKeys = {
  staff: (rfiId: string) => ['rfis', 'clarifications', rfiId] as const,
  vendor: (rfiId: string) => ['vendor', 'clarifications', rfiId] as const,
};

const seg = encodeURIComponent;
const post = (body: unknown): RequestInit => ({ method: 'POST', body: JSON.stringify(body) });

export const listStaffClarifications = (rfiId: string) =>
  api<StaffClarification[]>(`/api/rfis/${seg(rfiId)}/clarifications`);
export const listVendorClarifications = (rfiId: string) =>
  api<VendorClarifications>(`/api/vendor/rfis/${seg(rfiId)}/clarifications`);
export const askClarification = (rfiId: string, question: string) =>
  api<OwnClarification>(`/api/vendor/rfis/${seg(rfiId)}/clarifications`, post({ question }));
export const answerClarification = (id: string, publicQuestionText: string, answerText: string) =>
  api<StaffClarification>(`/api/clarifications/${seg(id)}/answer`, post({ publicQuestionText, answerText }));
export const unpublishClarification = (id: string, reason: string) =>
  api<StaffClarification>(`/api/clarifications/${seg(id)}/unpublish`, post({ reason }));
