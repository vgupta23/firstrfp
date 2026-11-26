import '@testing-library/jest-dom/vitest';
import { cleanup } from '@testing-library/react';
import { afterEach } from 'vitest';

afterEach(() => cleanup());

// jsdom lacks ResizeObserver, which survey-react-ui uses.
class ResizeObserverStub {
  observe(): void {}
  unobserve(): void {}
  disconnect(): void {}
}
globalThis.ResizeObserver ??= ResizeObserverStub;

// Newer Node versions define a global `localStorage` accessor that shadows jsdom's (undefined without
// --localstorage-file). Install a deterministic in-memory implementation so tests behave the same everywhere.
function createMemoryStorage() {
  let data = new Map<string, string>();
  return {
    getItem: (k: string) => (data.has(k) ? data.get(k)! : null),
    setItem: (k: string, v: string) => void data.set(k, String(v)),
    removeItem: (k: string) => void data.delete(k),
    clear: () => void (data = new Map()),
    key: (i: number) => [...data.keys()][i] ?? null,
    get length() {
      return data.size;
    },
  };
}
Object.defineProperty(window, 'localStorage', { value: createMemoryStorage(), configurable: true, writable: true });
Object.defineProperty(globalThis, 'localStorage', { value: window.localStorage, configurable: true, writable: true });
