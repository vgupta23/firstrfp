import { Splash } from '../components/Splash';
import { useAuth } from './AuthContext';

export function AuthError({ message }: { message: string }) {
  const { retry, logout } = useAuth();
  return (
    <Splash>
    <div role="alert" className="error">
      <p>Could not load your session: {message}</p>
      {retry && (
        <button type="button" onClick={retry}>
          Retry
        </button>
      )}{' '}
      <button type="button" onClick={logout}>
        Sign out
      </button>
    </div>
    </Splash>
  );
}
