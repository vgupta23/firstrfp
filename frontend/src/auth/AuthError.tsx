import { useAuth } from './AuthContext';

export function AuthError({ message }: { message: string }) {
  const { retry, logout } = useAuth();
  return (
    <div role="alert">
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
  );
}
