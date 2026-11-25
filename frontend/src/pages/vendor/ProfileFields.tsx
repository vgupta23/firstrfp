import { useId, type Dispatch, type SetStateAction } from 'react';
import {
  EMPLOYEE_RANGES,
  ENTITY_TYPES,
  MAX_OWNERS,
  emptyOwner,
  ownershipTotal,
  type AddressForm,
  type FormErrors,
  type ProfileFormState,
} from './profileForm';

interface Props {
  value: ProfileFormState;
  onChange: Dispatch<SetStateAction<ProfileFormState>>;
  errors: FormErrors;
  /** Registration also collects the tax ID and the login email; profile edit does not. */
  registration: boolean;
  disabled?: boolean;
}

interface TextProps {
  label: string;
  value: string;
  onChange(v: string): void;
  error?: string;
  type?: string;
  autoComplete?: string;
  required?: boolean;
  disabled?: boolean;
  help?: string;
}

function Text({ label, value, onChange, error, type = 'text', autoComplete, required, disabled, help }: TextProps) {
  const id = useId();
  return (
    <div className="field">
      <label htmlFor={id}>
        {label}
        {required ? ' *' : ''}
      </label>
      <input
        id={id}
        type={type}
        value={value}
        autoComplete={autoComplete}
        disabled={disabled}
        aria-invalid={error ? true : undefined}
        aria-describedby={[help && `${id}-help`, error && `${id}-err`].filter(Boolean).join(' ') || undefined}
        onChange={(e) => onChange(e.target.value)}
      />
      {help && <small id={`${id}-help`} className="muted">{help}</small>}
      {error && (
        <small id={`${id}-err`} className="error">
          {error}
        </small>
      )}
    </div>
  );
}

function Select({
  label,
  value,
  onChange,
  options,
  error,
  required,
  disabled,
}: {
  label: string;
  value: string;
  onChange(v: string): void;
  options: Array<{ value: string; label: string }>;
  error?: string;
  required?: boolean;
  disabled?: boolean;
}) {
  const id = useId();
  return (
    <div className="field">
      <label htmlFor={id}>
        {label}
        {required ? ' *' : ''}
      </label>
      <select
        id={id}
        value={value}
        disabled={disabled}
        aria-invalid={error ? true : undefined}
        aria-describedby={error ? `${id}-err` : undefined}
        onChange={(e) => onChange(e.target.value)}
      >
        <option value="">Select…</option>
        {options.map((o) => (
          <option key={o.value} value={o.value}>
            {o.label}
          </option>
        ))}
      </select>
      {error && (
        <small id={`${id}-err`} className="error">
          {error}
        </small>
      )}
    </div>
  );
}

function AddressFields({
  legend,
  name,
  prefix,
  value,
  onChange,
  errors,
  disabled,
}: {
  legend: string;
  name: string;
  prefix: string;
  value: AddressForm;
  onChange(a: AddressForm): void;
  errors: FormErrors;
  disabled?: boolean;
}) {
  const f = (key: keyof AddressForm, label: string, required: boolean, autoComplete: string) => (
    <Text
      label={`${name} ${label}`}
      required={required}
      disabled={disabled}
      autoComplete={autoComplete}
      value={value[key]}
      error={errors[`${prefix}.${key}`]}
      onChange={(v) => onChange({ ...value, [key]: v })}
    />
  );
  return (
    <fieldset disabled={disabled}>
      <legend>{legend}</legend>
      {f('line1', 'line 1', true, 'off')}
      {f('line2', 'line 2', false, 'off')}
      {f('city', 'city', true, 'off')}
      {f('state', 'state / region', true, 'off')}
      {f('postalCode', 'postal code', true, 'off')}
      {f('country', 'country', true, 'off')}
    </fieldset>
  );
}

export function ProfileFields({ value, onChange, errors, registration, disabled }: Props) {
  const set = <K extends keyof ProfileFormState>(key: K, v: ProfileFormState[K]) =>
    onChange((s) => ({ ...s, [key]: v }));
  const total = ownershipTotal(value.owners);
  const sameId = useId();
  const setOwner = (i: number, patch: Partial<ProfileFormState['owners'][number]>) =>
    onChange((s) => ({ ...s, owners: s.owners.map((o, j) => (j === i ? { ...o, ...patch } : o)) }));

  return (
    <>
      <fieldset disabled={disabled}>
        <legend>Company</legend>
        <Text label="Legal business name" required value={value.legalName} error={errors.legalName} onChange={(v) => set('legalName', v)} />
        <Text label="DBA (doing business as)" value={value.dba} error={errors.dba} onChange={(v) => set('dba', v)} />
        <Select
          label="Entity type"
          required
          value={value.entityType}
          error={errors.entityType}
          options={ENTITY_TYPES}
          onChange={(v) => set('entityType', v)}
        />
        {registration && (
          <Text
            label="Tax ID (EIN/TIN)"
            required
            type="password"
            autoComplete="off"
            value={value.taxId}
            error={errors.taxId}
            help="Stored encrypted and never shown again in full."
            onChange={(v) => set('taxId', v)}
          />
        )}
        <Text label="DUNS number" value={value.duns} error={errors.duns} onChange={(v) => set('duns', v)} />
        <Text
          label="Year established"
          type="number"
          value={value.yearEstablished}
          error={errors.yearEstablished}
          onChange={(v) => set('yearEstablished', v)}
        />
        <Select
          label="Employee count"
          value={value.employeeRange}
          error={errors.employeeRange}
          options={EMPLOYEE_RANGES.map((r) => ({ value: r, label: r }))}
          onChange={(v) => set('employeeRange', v)}
        />
        <Text label="Industry / NAICS code" value={value.naics} error={errors.naics} onChange={(v) => set('naics', v)} />
        <Text label="Website" value={value.website} error={errors.website} onChange={(v) => set('website', v)} />
      </fieldset>

      <AddressFields
        legend="Registered address"
        name="Registered address"
        prefix="registeredAddress"
        value={value.registered}
        errors={errors}
        disabled={disabled}
        onChange={(a) => set('registered', a)}
      />

      <fieldset disabled={disabled}>
        <legend>Mailing address</legend>
        <div className="row">
          <input
            id={sameId}
            type="checkbox"
            checked={value.sameMailing}
            onChange={(e) => set('sameMailing', e.target.checked)}
          />
          <label htmlFor={sameId}>Same as registered address</label>
        </div>
        {!value.sameMailing && (
          <AddressFields
            legend="Mailing address details"
            name="Mailing address"
            prefix="mailingAddress"
            value={value.mailing}
            errors={errors}
            disabled={disabled}
            onChange={(a) => set('mailing', a)}
          />
        )}
      </fieldset>

      <fieldset disabled={disabled}>
        <legend>Owners and principals</legend>
        {value.owners.map((o, i) => (
          <div className="row owner-row" key={i} role="group" aria-label={`Owner ${i + 1}`}>
            <Text
              label={`Owner ${i + 1} name`}
              required
              value={o.name}
              error={errors[`owners[${i}].name`]}
              onChange={(v) => setOwner(i, { name: v })}
            />
            <Text
              label={`Owner ${i + 1} title`}
              required
              value={o.title}
              error={errors[`owners[${i}].title`]}
              onChange={(v) => setOwner(i, { title: v })}
            />
            <Text
              label={`Owner ${i + 1} ownership %`}
              required
              type="number"
              value={o.percent}
              error={errors[`owners[${i}].ownershipPercent`]}
              onChange={(v) => setOwner(i, { percent: v })}
            />
            <button
              type="button"
              disabled={value.owners.length <= 1}
              onClick={() => onChange((s) => ({ ...s, owners: s.owners.filter((_, j) => j !== i) }))}
            >
              Remove owner {i + 1}
            </button>
          </div>
        ))}
        <button
          type="button"
          disabled={value.owners.length >= MAX_OWNERS}
          onClick={() => onChange((s) => ({ ...s, owners: [...s.owners, emptyOwner()] }))}
        >
          Add owner
        </button>
        <p aria-live="polite" className={total > 100 ? 'error' : 'muted'}>
          Total ownership: {total}%
        </p>
        {errors.ownershipTotal && <p className="error">{errors.ownershipTotal}</p>}
        {errors.owners && <p className="error">{errors.owners}</p>}
      </fieldset>

      <fieldset disabled={disabled}>
        <legend>Competent authority</legend>
        <p className="muted">
          The single person authorised to respond to RFIs and submit on behalf of the company.
          {registration && ' Their email address is the login for this account.'}
        </p>
        <Text label="First name" required value={value.ca.firstName} error={errors['competentAuthority.firstName']} onChange={(v) => set('ca', { ...value.ca, firstName: v })} />
        <Text label="Last name" required value={value.ca.lastName} error={errors['competentAuthority.lastName']} onChange={(v) => set('ca', { ...value.ca, lastName: v })} />
        <Text label="Job title" required value={value.ca.title} error={errors['competentAuthority.title']} onChange={(v) => set('ca', { ...value.ca, title: v })} />
        <Text label="Phone" required type="tel" value={value.ca.phone} error={errors['competentAuthority.phone']} onChange={(v) => set('ca', { ...value.ca, phone: v })} />
        {registration && (
          <Text
            label="Email (your login)"
            required
            type="email"
            autoComplete="email"
            value={value.ca.email}
            error={errors['competentAuthority.email']}
            onChange={(v) => set('ca', { ...value.ca, email: v })}
          />
        )}
      </fieldset>
    </>
  );
}
