import { useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { RegistrationError, registerVendor } from '../api/vendor';
import { ProfileFields } from './vendor/ProfileFields';
import { emptyForm, serverErrors, toRegistration, validateForm, type FormErrors } from './vendor/profileForm';

/** Same text for everyone: it must not reveal whether the email or tax ID is already registered. */
const CONFIRMATION = 'Check your email to verify your address and set your password.';

function failureMessage(e: unknown): string {
  if (e instanceof RegistrationError) {
    if (e.status === 429) return 'Too many attempts from your network. Please try again later.';
    if (e.status === 400) return 'Some details need attention. Please correct the highlighted fields.';
  }
  return 'Something went wrong. Please try again.';
}

export function Register() {
  const [form, setForm] = useState(emptyForm);
  const [errors, setErrors] = useState<FormErrors>({});
  const [pending, setPending] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const [done, setDone] = useState(false);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (pending) return;
    const found = validateForm(form, { registration: true });
    setErrors(found);
    setFailure(null);
    if (Object.keys(found).length > 0) return;
    setPending(true);
    try {
      await registerVendor(toRegistration(form));
      setForm(emptyForm()); // do not keep the tax ID in memory
      setDone(true);
    } catch (err) {
      if (err instanceof RegistrationError && err.status === 400) setErrors(serverErrors(err.fields));
      setFailure(failureMessage(err));
    } finally {
      setPending(false);
    }
  };

  if (done) {
    return (
      <main className="public">
        <h1>Vendor registration</h1>
        <p role="status" className="banner">
          {CONFIRMATION}
        </p>
        <p>
          <Link to="/">Back to sign in</Link>
        </p>
      </main>
    );
  }

  return (
    <main className="public">
      <h1>Vendor registration</h1>
      <p className="muted">Fields marked * are required. You will set your password after verifying your email.</p>
      <form onSubmit={(e) => void submit(e)} noValidate aria-label="Vendor registration">
        <ProfileFields value={form} onChange={setForm} errors={errors} registration />
        {failure && (
          <p role="alert" className="error">
            {failure}
          </p>
        )}
        <button type="submit" disabled={pending}>
          Register
        </button>
      </form>
    </main>
  );
}
