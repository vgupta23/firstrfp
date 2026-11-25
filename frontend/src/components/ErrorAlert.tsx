export function errorText(e: unknown): string {
  return e instanceof Error ? e.message : 'Something went wrong';
}

export function ErrorAlert({ error }: { error: unknown }) {
  if (!error) return null;
  return <p role="alert" className="error">{errorText(error)}</p>;
}
