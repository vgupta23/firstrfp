import type { Address, EntityType, ProfileUpdateInput, RegistrationInput, VendorProfile } from '../../api/vendor';

export const ENTITY_TYPES: Array<{ value: EntityType; label: string }> = [
  { value: 'LLC', label: 'LLC' },
  { value: 'CORPORATION', label: 'Corporation' },
  { value: 'PARTNERSHIP', label: 'Partnership' },
  { value: 'SOLE_PROPRIETOR', label: 'Sole proprietor' },
  { value: 'OTHER', label: 'Other' },
];
export const EMPLOYEE_RANGES = ['1-10', '11-50', '51-200', '201-500', '501-1000', '1001+'];
export const MAX_OWNERS = 10;

export interface AddressForm {
  line1: string;
  line2: string;
  city: string;
  state: string;
  postalCode: string;
  country: string;
}
export interface OwnerForm {
  name: string;
  title: string;
  percent: string;
}
export interface ProfileFormState {
  legalName: string;
  dba: string;
  entityType: string;
  taxId: string;
  duns: string;
  yearEstablished: string;
  employeeRange: string;
  naics: string;
  website: string;
  registered: AddressForm;
  sameMailing: boolean;
  mailing: AddressForm;
  owners: OwnerForm[];
  ca: { firstName: string; lastName: string; title: string; phone: string; email: string };
}
/** Errors keyed by the backend's field paths (e.g. `owners[0].name`) plus `ownershipTotal`. */
export type FormErrors = Record<string, string>;

export const emptyAddress = (): AddressForm => ({ line1: '', line2: '', city: '', state: '', postalCode: '', country: '' });
export const emptyOwner = (): OwnerForm => ({ name: '', title: '', percent: '' });

export const emptyForm = (): ProfileFormState => ({
  legalName: '',
  dba: '',
  entityType: '',
  taxId: '',
  duns: '',
  yearEstablished: '',
  employeeRange: '',
  naics: '',
  website: '',
  registered: emptyAddress(),
  sameMailing: true,
  mailing: emptyAddress(),
  owners: [emptyOwner()],
  ca: { firstName: '', lastName: '', title: '', phone: '', email: '' },
});

const addressForm = (a: Address | undefined): AddressForm => ({
  line1: a?.line1 ?? '',
  line2: a?.line2 ?? '',
  city: a?.city ?? '',
  state: a?.state ?? '',
  postalCode: a?.postalCode ?? '',
  country: a?.country ?? '',
});

export function formFromProfile(p: VendorProfile): ProfileFormState {
  const mailing = p.addresses?.mailingAddress;
  return {
    legalName: p.legalName,
    dba: p.dba ?? '',
    entityType: p.entityType,
    taxId: '',
    duns: p.duns ?? '',
    yearEstablished: p.yearEstablished == null ? '' : String(p.yearEstablished),
    employeeRange: p.employeeRange ?? '',
    naics: p.naics ?? '',
    website: p.website ?? '',
    registered: addressForm(p.addresses?.registeredAddress),
    sameMailing: !mailing,
    mailing: addressForm(mailing),
    owners: p.owners.length
      ? p.owners.map((o) => ({ name: o.name, title: o.title, percent: String(o.ownershipPercent) }))
      : [emptyOwner()],
    ca: { ...p.competentAuthority, email: p.contactEmail },
  };
}

const num = (s: string): number => (s.trim() === '' ? NaN : Number(s));

/** Total of the ownership percentages typed so far (ignores blank/invalid rows); rounded against float noise. */
export function ownershipTotal(owners: OwnerForm[]): number {
  const sum = owners.reduce((acc, o) => acc + (Number.isFinite(num(o.percent)) ? num(o.percent) : 0), 0);
  return Math.round(sum * 1e6) / 1e6;
}

const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

function checkAddress(prefix: string, a: AddressForm, errors: FormErrors): void {
  const req = (key: keyof AddressForm, max: number, label: string) => {
    const v = a[key].trim();
    if (!v) errors[`${prefix}.${key}`] = `${label} is required`;
    else if (v.length > max) errors[`${prefix}.${key}`] = `${label} must be at most ${max} characters`;
  };
  req('line1', 255, 'Address line 1');
  if (a.line2.length > 255) errors[`${prefix}.line2`] = 'Address line 2 must be at most 255 characters';
  req('city', 100, 'City');
  req('state', 100, 'State / region');
  req('postalCode', 20, 'Postal code');
  req('country', 100, 'Country');
}

/** Mirrors the backend Bean Validation rules (VendorRegistrationRequest / ProfileUpdate). */
export function validateForm(f: ProfileFormState, opts: { registration: boolean }): FormErrors {
  const e: FormErrors = {};
  const max = (key: string, v: string, n: number, label: string) => {
    if (v.length > n) e[key] = `${label} must be at most ${n} characters`;
  };
  if (!f.legalName.trim()) e.legalName = 'Legal business name is required';
  max('legalName', f.legalName, 255, 'Legal business name');
  max('dba', f.dba, 255, 'DBA');
  if (!f.entityType) e.entityType = 'Entity type is required';
  if (opts.registration) {
    const t = f.taxId.trim();
    if (!t) e.taxId = 'Tax ID is required';
    else if (!/^[0-9A-Za-z -]{5,20}$/.test(t)) e.taxId = 'Tax ID must be 5 to 20 letters, digits, spaces or hyphens';
    else if (t.replace(/[^0-9A-Za-z]/g, '').length < 5) e.taxId = 'Tax ID must contain at least 5 letters or digits';
  }
  max('duns', f.duns, 16, 'DUNS');
  if (f.yearEstablished.trim() !== '') {
    const y = num(f.yearEstablished);
    if (!Number.isInteger(y) || y < 1800 || y > 2100) e.yearEstablished = 'Year established must be between 1800 and 2100';
  }
  max('employeeRange', f.employeeRange, 32, 'Employee range');
  max('naics', f.naics, 16, 'NAICS');
  max('website', f.website, 255, 'Website');
  checkAddress('registeredAddress', f.registered, e);
  if (!f.sameMailing) checkAddress('mailingAddress', f.mailing, e);

  if (f.owners.length < 1) e.owners = 'At least one owner or principal is required';
  if (f.owners.length > MAX_OWNERS) e.owners = `At most ${MAX_OWNERS} owners or principals`;
  f.owners.forEach((o, i) => {
    if (!o.name.trim()) e[`owners[${i}].name`] = 'Name is required';
    else max(`owners[${i}].name`, o.name, 255, 'Name');
    if (!o.title.trim()) e[`owners[${i}].title`] = 'Title is required';
    else max(`owners[${i}].title`, o.title, 100, 'Title');
    const p = num(o.percent);
    if (!Number.isFinite(p)) e[`owners[${i}].ownershipPercent`] = 'Ownership % is required';
    else if (p < 0 || p > 100) e[`owners[${i}].ownershipPercent`] = 'Ownership % must be between 0 and 100';
  });
  if (ownershipTotal(f.owners) > 100) e.ownershipTotal = 'Ownership percentages must total at most 100%';

  const ca = f.ca;
  const caReq = (key: 'firstName' | 'lastName' | 'title' | 'phone', n: number, label: string) => {
    if (!ca[key].trim()) e[`competentAuthority.${key}`] = `${label} is required`;
    else max(`competentAuthority.${key}`, ca[key].trim(), n, label);
  };
  caReq('firstName', 100, 'First name');
  caReq('lastName', 100, 'Last name');
  caReq('title', 100, 'Title');
  caReq('phone', 32, 'Phone');
  if (opts.registration) {
    const em = ca.email.trim();
    if (!em) e['competentAuthority.email'] = 'Email is required';
    else if (!EMAIL.test(em) || em.length > 320) e['competentAuthority.email'] = 'Enter a valid email address';
  }
  return e;
}

const opt = (s: string): string | undefined => (s.trim() === '' ? undefined : s.trim());
const addr = (a: AddressForm): Address => ({
  line1: a.line1.trim(),
  line2: opt(a.line2),
  city: a.city.trim(),
  state: a.state.trim(),
  postalCode: a.postalCode.trim(),
  country: a.country.trim(),
});

function common(f: ProfileFormState) {
  return {
    legalName: f.legalName.trim(),
    dba: opt(f.dba),
    entityType: f.entityType,
    duns: opt(f.duns),
    yearEstablished: f.yearEstablished.trim() === '' ? undefined : Number(f.yearEstablished),
    employeeRange: opt(f.employeeRange),
    naics: opt(f.naics),
    website: opt(f.website),
    registeredAddress: addr(f.registered),
    mailingAddress: f.sameMailing ? undefined : addr(f.mailing),
    owners: f.owners.map((o) => ({ name: o.name.trim(), title: o.title.trim(), ownershipPercent: Number(o.percent) })),
  };
}
const authority = (f: ProfileFormState) => ({
  firstName: f.ca.firstName.trim(),
  lastName: f.ca.lastName.trim(),
  title: f.ca.title.trim(),
  phone: f.ca.phone.trim(),
});

export const toRegistration = (f: ProfileFormState): RegistrationInput => ({
  ...common(f),
  taxId: f.taxId.trim(),
  competentAuthority: { ...authority(f), email: f.ca.email.trim() },
});

export const toProfileUpdate = (f: ProfileFormState): ProfileUpdateInput => ({
  ...common(f),
  competentAuthority: authority(f),
});

/** Maps backend 400 field names to the form's error keys. */
export function serverErrors(fields: string[]): FormErrors {
  const e: FormErrors = {};
  for (const f of fields) {
    const key = f === 'ownershipTotalValid' ? 'ownershipTotal' : f === 'taxIdLongEnough' ? 'taxId' : f;
    e[key] = 'Please check this value';
  }
  return e;
}
