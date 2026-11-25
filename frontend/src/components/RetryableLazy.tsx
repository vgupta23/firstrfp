import { createElement, Suspense, useState, type ComponentType } from 'react';
import { ErrorBoundary, lazyWithRetry } from './ErrorBoundary';

interface Props<P extends object> {
  /** Dynamic import of the component, e.g. () => import('./Heavy'). Must be a stable reference. */
  load: () => Promise<{ default: ComponentType<P> }>;
  /** Human name used in messages, e.g. "The form designer". */
  label: string;
  componentProps: P;
}

/** Lazy-loads a component; if the chunk fails to load, shows an alert with Retry and Reload. */
export function RetryableLazy<P extends object>({ load, label, componentProps }: Props<P>) {
  const [Comp, setComp] = useState(() => lazyWithRetry(load));
  return (
    <ErrorBoundary
      fallback={(_error, reset) => (
        <div role="alert" className="error">
          <p>{label} could not be loaded.</p>
          <button
            type="button"
            onClick={() => {
              setComp(() => lazyWithRetry(load)); // a rejected React.lazy is cached; make a new one
              reset();
            }}
          >
            Retry
          </button>{' '}
          <button type="button" onClick={() => window.location.reload()}>
            Reload page
          </button>
        </div>
      )}
    >
      <Suspense fallback={<p role="status">Loading…</p>}>
        {createElement(Comp as unknown as ComponentType<object>, componentProps)}
      </Suspense>
    </ErrorBoundary>
  );
}
