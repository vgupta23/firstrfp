import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { TAGLINE } from '../components/Logo';
import { PublicShell } from '../components/PublicShell';

const BUYER_STEPS = [
  'Create a request for information from the question bank or your own questions.',
  'Legal reviews and approves it, then you publish it with a deadline.',
  'Qualified suppliers respond; ask and answer clarifications and send addenda.',
  'Compare the responses and export them.',
];
const SUPPLIER_STEPS = [
  'Register your company and confirm your email address.',
  'Upload your NDA and credit-check documents for vetting.',
  'Once qualified, answer the RFIs you are invited to.',
  'Ask clarification questions and track your submitted responses.',
];

/** Public start page for visitors who are not signed in. */
export function Landing() {
  const { signIn } = useAuth();
  return (
    <PublicShell wide>
      <section className="landing-intro" aria-labelledby="landing-title">
        <h1 id="landing-title">Run RFIs from request to response</h1>
        <p className="landing-lead">{TAGLINE}. Publish requests for information, collect structured supplier responses and keep every step reviewed and on record.</p>
        <div className="landing-actions">
          <button type="button" className="btn btn-primary" onClick={() => signIn('/')}>
            Sign in
          </button>
          <Link to="/register" className="btn btn-secondary btn-accent">
            Register your company as a supplier
          </Link>
        </div>
      </section>
      <section aria-labelledby="how-title" className="landing-how">
        <h2 id="how-title">How it works</h2>
        <div className="landing-columns">
          <div>
            <h3>For buyers</h3>
            <ol>
              {BUYER_STEPS.map((t) => (
                <li key={t}>{t}</li>
              ))}
            </ol>
          </div>
          <div>
            <h3>For suppliers</h3>
            <ol>
              {SUPPLIER_STEPS.map((t) => (
                <li key={t}>{t}</li>
              ))}
            </ol>
          </div>
        </div>
      </section>
      <p className="public-links muted">
        Already registered?{' '}
        <button type="button" className="link" onClick={() => signIn('/')}>
          Sign in
        </button>
      </p>
    </PublicShell>
  );
}
