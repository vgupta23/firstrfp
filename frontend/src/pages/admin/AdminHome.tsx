import { useState } from 'react';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ADMIN_PAGE_SIZE, createAdminUser, INTERNAL_ROLES, listAdminUsers, setAdminUserEnabled, setAdminUserRoles, staffKeys,
  type AdminUser, type InternalRole,
} from '../../api/staff';
import { useAuth } from '../../auth/AuthContext';
import { ErrorAlert } from '../../components/ErrorAlert';

const OWN_ROLE_TIP = 'You cannot remove your own admin role';
const OWN_DISABLE_TIP = 'You cannot disable your own account';
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

function UserRow({ u, isSelf }: { u: AdminUser; isSelf: boolean }) {
  const qc = useQueryClient();
  const [roles, setRoles] = useState<string[]>(u.roles);
  const [localError, setLocalError] = useState<string | null>(null);
  const refresh = () => qc.invalidateQueries({ queryKey: staffKeys.users });
  const saveRoles = useMutation({ mutationFn: () => setAdminUserRoles(u.id, roles), onSuccess: refresh });
  const toggle = useMutation({ mutationFn: (enabled: boolean) => setAdminUserEnabled(u.id, enabled), onSuccess: refresh });

  const dirty = roles.length !== u.roles.length || roles.some((r) => !u.roles.includes(r));
  const onSave = () => {
    if (roles.length === 0) return setLocalError('At least one role is required');
    setLocalError(null);
    saveRoles.mutate();
  };
  const onToggle = () => {
    if (u.enabled && !window.confirm(`Disable ${u.email}? They will no longer be able to sign in.`)) return;
    toggle.mutate(!u.enabled);
  };

  return (
    <tr>
      <td>{u.email}</td>
      <td>{u.firstName} {u.lastName}</td>
      <td>
        {INTERNAL_ROLES.map((r) => {
          const lockedSelf = isSelf && r === 'admin_role';
          return (
            <label key={r} style={{ marginRight: '0.75rem' }} title={lockedSelf ? OWN_ROLE_TIP : undefined}>
              <input
                type="checkbox"
                checked={roles.includes(r)}
                disabled={lockedSelf}
                title={lockedSelf ? OWN_ROLE_TIP : undefined}
                onChange={(e) => setRoles(e.target.checked ? [...roles, r] : roles.filter((x) => x !== r))}
              />{' '}
              {r}
            </label>
          );
        })}
        <button type="button" onClick={onSave} disabled={!dirty || saveRoles.isPending}>Save roles</button>
        {localError ? <p role="alert" className="error">{localError}</p> : <ErrorAlert error={saveRoles.error ?? toggle.error} />}
      </td>
      <td>{u.enabled ? 'Yes' : 'No'}</td>
      <td>
        <button
          type="button"
          onClick={onToggle}
          disabled={(isSelf && u.enabled) || toggle.isPending}
          title={isSelf ? OWN_DISABLE_TIP : undefined}
        >
          {u.enabled ? 'Disable' : 'Enable'}
        </button>
      </td>
    </tr>
  );
}

function CreateUser() {
  const qc = useQueryClient();
  const [form, setForm] = useState({ email: '', firstName: '', lastName: '', role: 'sme_role' as InternalRole });
  const [localError, setLocalError] = useState<string | null>(null);
  const [sentTo, setSentTo] = useState<string | null>(null);
  const create = useMutation({
    mutationFn: () => createAdminUser({ ...form, email: form.email.trim(), firstName: form.firstName.trim(), lastName: form.lastName.trim() }),
    onSuccess: (u) => {
      setSentTo(u.email);
      setForm({ email: '', firstName: '', lastName: '', role: 'sme_role' });
      void qc.invalidateQueries({ queryKey: staffKeys.users });
    },
  });
  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    setSentTo(null);
    const email = form.email.trim();
    const first = form.firstName.trim();
    const last = form.lastName.trim();
    let err: string | null = null;
    if (!EMAIL_RE.test(email) || email.length > 254) err = 'Enter a valid email address (max 254 characters)';
    else if (!first || !last) err = 'First and last name are required';
    else if (first.length > 100 || last.length > 100) err = 'Names must be at most 100 characters';
    setLocalError(err);
    create.reset();
    if (!err) create.mutate();
  };
  return (
    <form className="panel" onSubmit={submit} noValidate>
      <h2>Create internal user</h2>
      <div className="row">
        <label htmlFor="cu-email">Email</label>
        <input id="cu-email" type="email" value={form.email} onChange={(e) => setForm({ ...form, email: e.target.value })} />
        <label htmlFor="cu-first">First name</label>
        <input id="cu-first" value={form.firstName} onChange={(e) => setForm({ ...form, firstName: e.target.value })} />
        <label htmlFor="cu-last">Last name</label>
        <input id="cu-last" value={form.lastName} onChange={(e) => setForm({ ...form, lastName: e.target.value })} />
        <label htmlFor="cu-role">Role</label>
        <select id="cu-role" value={form.role} onChange={(e) => setForm({ ...form, role: e.target.value as InternalRole })}>
          {INTERNAL_ROLES.map((r) => <option key={r} value={r}>{r}</option>)}
        </select>
        <button type="submit" disabled={create.isPending}>Create user</button>
      </div>
      {localError ? <p role="alert" className="error">{localError}</p> : <ErrorAlert error={create.error} />}
      {sentTo && <p role="status">User created. A set-password email was sent to {sentTo}.</p>}
    </form>
  );
}

export function AdminHome() {
  const { user } = useAuth();
  const [first, setFirst] = useState(0);
  const users = useQuery({
    queryKey: staffKeys.usersPage(first),
    queryFn: () => listAdminUsers(first, ADMIN_PAGE_SIZE),
    placeholderData: keepPreviousData,
  });
  const myEmail = user?.email?.toLowerCase();

  return (
    <section>
      <h1>Admin</h1>
      <CreateUser />
      <h2>Internal users</h2>
      <ErrorAlert error={users.error} />
      {users.isPending && <p role="status">Loading…</p>}
      {users.data && (
        <table>
          <thead><tr><th>Email</th><th>Name</th><th>Roles</th><th>Enabled</th><th /></tr></thead>
          <tbody>
            {users.data.map((u) => (
              <UserRow key={`${u.id}:${u.roles.join(',')}:${u.enabled}`} u={u} isSelf={u.email.toLowerCase() === myEmail} />
            ))}
          </tbody>
        </table>
      )}
      <div className="row">
        <button type="button" onClick={() => setFirst(Math.max(0, first - ADMIN_PAGE_SIZE))} disabled={first === 0}>Previous</button>
        <span className="muted">Users {first + 1} to {first + (users.data?.length ?? 0)}</span>
        <button type="button" onClick={() => setFirst(first + ADMIN_PAGE_SIZE)} disabled={(users.data?.length ?? 0) < ADMIN_PAGE_SIZE}>Next</button>
      </div>
    </section>
  );
}
