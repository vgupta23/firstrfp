import { useContext, useEffect, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { RegistrationError, registerVendor } from '../api/vendor';
import { AuthContext } from '../auth/AuthContext';
import { PublicShell } from '../components/PublicShell';
import { ProfileFields } from './vendor/ProfileFields';
import { emptyForm, serverErrors, toRegistration, validateForm, type FormErrors } from './vendor/profileForm';

/** Same text for everyone: it must not reveal whether the email or tax ID is already registered. */
const CONFIRMATION = 'Check your email to verify your address and set your password.';

function failureMessage(e: unknown): string {
  if (e instanceof RegistrationError) {
    if (e.status === 429) return 'Too many attempts from your network. Please try again later.';
    if (e.status === 400 && e.fields.length === 0) return 'The form could not be processed. Please check your details and try again.';
    if (e.status === 400) return 'Some details need attention. Please correct the highlighted fields.';
  }
  return 'Something went wrong. Please try again.';
}

/** Links for people who landed here by mistake: sign in, or back to the landing page. */
function RegisterFooter() {
  const auth = useContext(AuthContext); // absent in isolated tests; the real app always has a provider
  return (
    <p className="public-links muted">
      Already registered?{' '}
      <button type="button" className="link" onClick={() => auth?.signIn('/')}>
        Sign in
      </button>
      {' · '}
      <Link to="/">Back to the start page</Link>
    </p>
  );
}

export function Register() {
  const [form, setForm] = useState(emptyForm);
  const [errors, setErrors] = useState<FormErrors>({});
  const [pending, setPending] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const [done, setDone] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const formRef = useRef<HTMLFormElement>(null);
  const summaryRef = useRef<HTMLDivElement>(null);

  // After a failed validation, move focus to the first invalid field (or the summary when none is a field).
  useEffect(() => {
    if (attempt === 0) return;
    const first = formRef.current?.querySelector<HTMLElement>('[aria-invalid="true"]');
    (first ?? summaryRef.current)?.focus();
  }, [attempt]);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (pending) return;
    const found = validateForm(form, { registration: true });
    setErrors(found);
    setFailure(null);
    if (Object.keys(found).length > 0) {
      setAttempt((n) => n + 1);
      return;
    }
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
      <PublicShell>
        <h1>Vendor registration</h1>
        <p role="status" className="banner banner-ok">
          {CONFIRMATION}
        </p>
        <p>
          <Link to="/">Back to the start page</Link>
        </p>
      </PublicShell>
    );
  }

  return (
    <PublicShell>
      <h1>Vendor registration</h1>
      <p className="muted">Fields marked * are required. You will set your password after verifying your email.</p>
      <form ref={formRef} onSubmit={(e) => void submit(e)} noValidate aria-label="Vendor registration">
        {Object.keys(errors).length > 0 && !failure && (
          <div ref={summaryRef} role="alert" tabIndex={-1} className="error">
            <p>Please fix the following before registering:</p>
            <ul>
              {Object.entries(errors).map(([key, msg]) => (
                <li key={key}>{msg}</li>
              ))}
            </ul>
          </div>
        )}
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
      <RegisterFooter />
    </PublicShell>
  );
}
