import { existsSync } from 'node:fs';
import { resolve } from 'node:path';

const REQUIRED = [
  'E2E_BASE_URL',
  'E2E_KEYCLOAK_URL',
  'E2E_MAILPIT_URL',
  'E2E_SEED_PASSWORD',
  'E2E_TOTP_SECRET_BASE32',
] as const;

let loaded = false;

/** Loads frontend/e2e/.env.local (never committed) into process.env; real environment variables win. */
export function loadE2eEnv(): void {
  if (loaded) return;
  loaded = true;
  const file = resolve(import.meta.dirname, '..', '.env.local');
  if (existsSync(file)) process.loadEnvFile(file);
  const missing = REQUIRED.filter((k) => !process.env[k]);
  if (missing.length > 0) {
    throw new Error(
      `Missing e2e environment variables: ${missing.join(', ')}. ` +
        'Copy frontend/e2e/.env.example to frontend/e2e/.env.local and fill in the values (see README, "End-to-end tests").',
    );
  }
}

export function env(name: (typeof REQUIRED)[number]): string {
  loadE2eEnv();
  const v = process.env[name]!;
  return name.endsWith('_URL') ? v.replace(/\/+$/, '') : v;
}
