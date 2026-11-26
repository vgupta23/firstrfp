import { api, apiBlob } from './client';
import type { VendorProfile, VendorStatus } from './vendor';

/** Staff-side access: vendor vetting, question bank maintenance and admin user management. */

export interface VendorSummary {
  id: string;
  legalName: string;
  contactEmail: string;
  status: VendorStatus;
  decisionNote: string | null;
  taxIdLast4: string | null;
  createdAt: string;
  updatedAt: string;
  qualifiedUntil?: string | null;
  expiredAt?: string | null;
}

export type BankItem = import('./rfis').BankQuestion;

export type InternalRole = 'sme_role' | 'legal_role' | 'admin_role';
export const INTERNAL_ROLES: InternalRole[] = ['sme_role', 'legal_role', 'admin_role'];

export interface AdminUser {
  id: string;
  email: string;
  firstName: string;
  lastName: string;
  enabled: boolean;
  roles: string[];
}

export interface CreateUserInput {
  email: string;
  firstName: string;
  lastName: string;
  role: InternalRole;
}

export interface BankInput {
  category: string | null;
  tags: string[];
  questionJson: string;
}

export const staffKeys = {
  vendors: (status: VendorStatus | 'ALL') => ['vendors', 'list', status] as const,
  vendor: (id: string) => ['vendors', 'detail', id] as const,
  vendorsAll: ['vendors'] as const,
  users: ['admin', 'users'] as const,
  usersPage: (first: number) => ['admin', 'users', first] as const,
};

const seg = encodeURIComponent;
const post = (body?: unknown): RequestInit => ({ method: 'POST', body: JSON.stringify(body ?? {}) });
const put = (body: unknown): RequestInit => ({ method: 'PUT', body: JSON.stringify(body) });

export const listVendors = (status: VendorStatus | 'ALL') =>
  api<VendorSummary[]>(status === 'ALL' ? '/api/vendors' : `/api/vendors?status=${seg(status)}`);
export const getVendor = (id: string) => api<VendorProfile>(`/api/vendors/${seg(id)}`);
/** qualifiedUntil is an ISO UTC instant; omitted means the server default (now + 12 months). */
export const qualifyVendor = (id: string, note: string, qualifiedUntil?: string) =>
  api<VendorProfile>(`/api/vendors/${seg(id)}/qualify`, post({ note: note || null, qualifiedUntil }));
export const rejectVendor = (id: string, note: string) => api<VendorProfile>(`/api/vendors/${seg(id)}/reject`, post({ note }));
export const prevetVendor = (id: string, qualifiedUntil?: string) =>
  api<VendorProfile>(`/api/vendors/${seg(id)}/prevet`, post({ qualifiedUntil }));
export const downloadVendorDocument = (vendorId: string, docId: string) =>
  apiBlob(`/api/vendors/${seg(vendorId)}/documents/${seg(docId)}`);

export const createBankItem = (input: BankInput) => api<BankItem>('/api/bank', post(input));
export const updateBankItem = (id: string, input: BankInput) => api<BankItem>(`/api/bank/${seg(id)}`, put(input));
export const deactivateBankItem = (id: string) => api<void>(`/api/bank/${seg(id)}`, { method: 'DELETE' });

export const ADMIN_PAGE_SIZE = 50;
export const listAdminUsers = (first = 0, max = ADMIN_PAGE_SIZE) => api<AdminUser[]>(`/api/admin/users?first=${first}&max=${max}`);
export const createAdminUser = (input: CreateUserInput) => api<AdminUser>('/api/admin/users', post(input));
export const setAdminUserRoles = (id: string, roles: string[]) => api<AdminUser>(`/api/admin/users/${seg(id)}/roles`, put({ roles }));
export const setAdminUserEnabled = (id: string, enabled: boolean) => api<AdminUser>(`/api/admin/users/${seg(id)}/enabled`, put({ enabled }));
