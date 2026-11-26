import { api, ApiError } from './client';
import { config } from '../config';
import type { RfiStatus } from './rfis';

/** All vendor-facing API access lives here. */

export type VendorStatus = 'REGISTERED' | 'DOCS_SUBMITTED' | 'QUALIFIED' | 'REJECTED' | 'EXPIRED';
export type DocumentType = 'NDA' | 'CREDIT_CHECK' | 'OTHER';
export type EntityType = 'LLC' | 'CORPORATION' | 'PARTNERSHIP' | 'SOLE_PROPRIETOR' | 'OTHER';

export interface Address {
  line1: string;
  line2?: string | null;
  city: string;
  state: string;
  postalCode: string;
  country: string;
}

export interface Owner {
  name: string;
  title: string;
  ownershipPercent: number;
}

export interface Authority {
  firstName: string;
  lastName: string;
  title: string;
  phone: string;
}

export interface VendorDocument {
  id: string;
  docType: DocumentType;
  fileName: string;
  contentType: string;
  sizeBytes: number | null;
  uploadedAt: string;
  current: boolean;
}

export interface VendorProfile {
  id: string;
  legalName: string;
  dba: string | null;
  contactEmail: string;
  entityType: EntityType;
  taxIdLast4: string | null;
  duns: string | null;
  yearEstablished: number | null;
  employeeRange: string | null;
  naics: string | null;
  website: string | null;
  addresses: { registeredAddress?: Address; mailingAddress?: Address };
  owners: Owner[];
  competentAuthority: Authority;
  status: VendorStatus;
  decisionNote: string | null;
  documents: VendorDocument[];
  /** End of the current qualification (null: never expires, or not qualified). */
  qualifiedUntil?: string | null;
  /** When the qualification lapsed (EXPIRED vendors only). */
  expiredAt?: string | null;
}

/** Body of POST /api/public/vendor-registration. */
export interface RegistrationInput {
  legalName: string;
  dba?: string;
  entityType: string;
  taxId: string;
  duns?: string;
  yearEstablished?: number;
  employeeRange?: string;
  naics?: string;
  website?: string;
  registeredAddress: Address;
  mailingAddress?: Address;
  owners: Owner[];
  competentAuthority: Authority & { email: string };
}

/** Body of PUT /api/vendor/profile (no tax ID, no email). */
export type ProfileUpdateInput = Omit<RegistrationInput, 'taxId' | 'competentAuthority'> & {
  competentAuthority: Authority;
};

export interface VendorRfi {
  id: string;
  rfiNumber: string;
  title: string;
  description: string | null;
  surveyJson: string;
  closeAt: string | null;
  status: RfiStatus;
}

export type ResponseStatus = 'DRAFT' | 'SUBMITTED' | 'WITHDRAWN';

/** The vendor's own response: the draft they edit, their last submitted version and where they stand. */
export interface OwnResponse {
  id: string;
  rfiId: string;
  versionId: string;
  draftJson: string | null;
  submittedJson: string | null;
  status: ResponseStatus;
  submittedAt: string | null;
  updatedAt: string;
  hasUnsubmittedChanges: boolean;
}

/** A vendor's own past response with the frozen survey version it answered (submitted version if any, else the draft). */
export interface OwnResponseDetail {
  rfiId: string;
  rfiNumber: string;
  title: string;
  rfiStatus: RfiStatus;
  closeAt: string | null;
  versionId: string;
  versionNo: number;
  surveyJson: string;
  answersJson: string;
  status: ResponseStatus;
  submittedAt: string | null;
  updatedAt: string;
}

export interface ResponseSummary {
  rfiId: string;
  rfiNumber: string;
  title: string;
  rfiStatus: RfiStatus;
  status: ResponseStatus;
  submittedAt: string | null;
  updatedAt: string;
}

export const vendorKeys = {
  profile: ['vendor', 'profile'] as const,
  rfis: ['vendor', 'rfis'] as const,
  rfi: (id: string) => ['vendor', 'rfi', id] as const,
  response: (id: string) => ['vendor', 'response', id] as const,
  responses: ['vendor', 'responses'] as const,
  responseDetail: (rfiId: string) => ['vendor', 'responseDetail', rfiId] as const,
};

const seg = encodeURIComponent;

export const getVendorProfile = () => api<VendorProfile>('/api/vendor/profile');
export const updateVendorProfile = (input: ProfileUpdateInput) =>
  api<VendorProfile>('/api/vendor/profile', { method: 'PUT', body: JSON.stringify(input) });

export function uploadVendorDocument(type: DocumentType, file: File): Promise<VendorDocument> {
  const form = new FormData();
  form.append('type', type);
  form.append('file', file);
  return api<VendorDocument>('/api/vendor/documents', { method: 'POST', body: form });
}

export const listVendorRfis = () => api<VendorRfi[]>('/api/vendor/rfis');
export const getVendorRfi = (id: string) => api<VendorRfi>(`/api/vendor/rfis/${seg(id)}`);
export const listVendorResponses = () => api<ResponseSummary[]>('/api/vendor/responses');

/** Read-only history view; works for any vendor status and for closed RFIs. */
export const getVendorResponseDetail = (rfiId: string) =>
  api<OwnResponseDetail>(`/api/vendor/responses/${seg(rfiId)}`);

/** Resolves to null when the vendor has not answered yet (404). */
export async function getVendorResponse(rfiId: string): Promise<OwnResponse | null> {
  try {
    return await api<OwnResponse>(`/api/vendor/rfis/${seg(rfiId)}/response`);
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) return null;
    throw e;
  }
}

/** Saves the DRAFT only (create or update); staff keep seeing the last submitted version. */
export const saveVendorResponse = (rfiId: string, answersJson: string) =>
  api<OwnResponse>(`/api/vendor/rfis/${seg(rfiId)}/response`, { method: 'PUT', body: JSON.stringify({ answersJson }) });

/** Publishes the draft to staff; an optional answersJson is saved as the draft first. 400 lists missing required questions. */
export const submitVendorResponse = (rfiId: string, answersJson?: string) =>
  api<OwnResponse>(`/api/vendor/rfis/${seg(rfiId)}/response/submit`, {
    method: 'POST',
    body: answersJson === undefined ? undefined : JSON.stringify({ answersJson }),
  });

/** Hides a submitted response from staff (allowed while the RFI is open); it can be submitted again. */
export const withdrawVendorResponse = (rfiId: string) =>
  api<OwnResponse>(`/api/vendor/rfis/${seg(rfiId)}/response/withdraw`, { method: 'POST' });

export class RegistrationError extends ApiError {
  readonly fields: string[];
  constructor(status: number, message: string, fields: string[] = []) {
    super(status, message);
    this.name = 'RegistrationError';
    this.fields = fields;
  }
}

/** Public endpoint: no token. Resolves on 202; rejects with RegistrationError (400 carries field names). */
export async function registerVendor(input: RegistrationInput): Promise<void> {
  let res: Response;
  try {
    res = await fetch(`${config.apiUrl}/api/public/vendor-registration`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(input),
    });
  } catch {
    throw new RegistrationError(0, 'Network error');
  }
  if (res.status === 202) return;
  let fields: string[] = [];
  if (res.status === 400) {
    try {
      const body = (await res.json()) as { fields?: unknown };
      if (Array.isArray(body.fields)) fields = body.fields.filter((f): f is string => typeof f === 'string');
    } catch {
      /* no body */
    }
  }
  throw new RegistrationError(res.status, `Registration failed (${res.status})`, fields);
}
