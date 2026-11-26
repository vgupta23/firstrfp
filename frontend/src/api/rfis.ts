import { api, apiBlob } from './client';

export type RfiStatus = 'DRAFT' | 'LEGAL_REVIEW' | 'APPROVED' | 'PUBLISHED' | 'CLOSED';
export type RfiScope = 'active' | 'history';
export type WorkflowAction = 'submit' | 'approve' | 'return' | 'publish' | 'close';

export interface Rfi {
  id: string;
  rfiNumber: string;
  title: string;
  description: string | null;
  status: RfiStatus;
  createdBy: string;
  surveyJson: string | null;
  createdAt: string;
  closeAt: string | null;
  lastReturnComment: string | null;
}

export interface BankQuestion {
  id: string;
  category: string | null;
  tags: string[];
  questionJson: string;
  active: boolean;
  createdBy: string;
}

export interface CreateRfiInput {
  title: string;
  description?: string;
  /** ISO-8601 UTC instant. */
  closeAt?: string;
}

export interface PromoteInput {
  questionName: string;
  category?: string;
  tags?: string[];
}

export interface StaffResponse {
  id: string;
  rfiId: string;
  vendorId: string;
  vendorName: string;
  versionId: string;
  /** The last submitted version; staff never see drafts. */
  submittedJson: string;
  submittedAt: string;
  updatedAt: string;
}

export interface RfiVersion {
  id: string;
  versionNo: number;
  approvedAt: string;
  surveyJson: string;
}

export interface AuditEntry {
  seq: number;
  at: string;
  actorId: string | null;
  action: string;
  detail: Record<string, unknown> | null;
}

export const rfiKeys = {
  responses: (id: string) => ['rfis', 'responses', id] as const,
  versions: (id: string) => ['rfis', 'versions', id] as const,
  history: (id: string) => ['rfis', 'history', id] as const,
  all: ['rfis'] as const,
  list: (scope: RfiScope) => ['rfis', 'list', scope] as const,
  detail: (id: string) => ['rfis', 'detail', id] as const,
  bank: (category: string, q: string) => ['bank', category, q] as const,
};

const json = (body: unknown): RequestInit => ({ method: 'POST', body: JSON.stringify(body) });
const seg = encodeURIComponent;

export const listRfis = (scope: RfiScope) => api<Rfi[]>(`/api/rfis?scope=${scope}`);
export const getRfi = (id: string) => api<Rfi>(`/api/rfis/${seg(id)}`);
export const createRfi = (input: CreateRfiInput) => api<Rfi>('/api/rfis', json(input));
export const saveSurvey = (id: string, surveyJson: string) =>
  api<Rfi>(`/api/rfis/${seg(id)}/survey`, { method: 'PUT', body: JSON.stringify({ surveyJson }) });
export const addBankQuestions = (id: string, bankItemIds: string[]) =>
  api<Rfi>(`/api/rfis/${seg(id)}/questions`, json({ bankItemIds }));
export const promoteQuestion = (id: string, input: PromoteInput) =>
  api<BankQuestion>(`/api/rfis/${seg(id)}/promote-question`, json(input));
export const runWorkflow = (id: string, action: WorkflowAction, comment?: string) =>
  api<Rfi>(`/api/rfis/${seg(id)}/${action}`, json(action === 'return' ? { comment } : {}));

/** ISO-8601 UTC instant; allowed before publication (owner SME or Legal). */
export const setDeadline = (id: string, closeAt: string) =>
  api<Rfi>(`/api/rfis/${seg(id)}/deadline`, { method: 'PUT', body: JSON.stringify({ closeAt }) });
/** Moves the deadline of a published RFI later (owner SME). */
export const extendDeadline = (id: string, closeAt: string) =>
  api<Rfi>(`/api/rfis/${seg(id)}/extend`, json({ closeAt }));

export function listBank(category: string, q: string): Promise<BankQuestion[]> {
  const p = new URLSearchParams();
  if (category) p.set('category', category);
  if (q) p.set('q', q);
  const qs = p.toString();
  return api<BankQuestion[]>(`/api/bank${qs ? `?${qs}` : ''}`);
}

export const listResponses = (id: string) => api<StaffResponse[]>(`/api/rfis/${seg(id)}/responses`);
export type ExportFormat = 'csv' | 'xlsx';
/** Authenticated download of the submitted responses as CSV or Excel. */
export const exportResponses = (id: string, format: ExportFormat) =>
  apiBlob(`/api/rfis/${seg(id)}/responses/export?format=${format}`);
export const listVersions = (id: string) => api<RfiVersion[]>(`/api/rfis/${seg(id)}/versions`);
export const getHistory = (id: string) => api<AuditEntry[]>(`/api/rfis/${seg(id)}/history`);
