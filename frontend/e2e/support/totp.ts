import { createHmac } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const ALPHABET = 'ABCDEFGHIJKLM' + 'NOPQRSTUVWXYZ' + '234567';
const STEP_MS = 30_000;

function base32Decode(input: string): Buffer {
  const clean = input.replace(/[\s=-]/g, '').toUpperCase();
  let bits = '';
  for (const ch of clean) {
    const v = ALPHABET.indexOf(ch);
    if (v < 0) throw new Error('Invalid base32 TOTP secret');
    bits += v.toString(2).padStart(5, '0');
  }
  const bytes: number[] = [];
  for (let i = 0; i + 8 <= bits.length; i += 8) bytes.push(parseInt(bits.slice(i, i + 8), 2));
  return Buffer.from(bytes);
}

/** RFC 6238 TOTP (HMAC-SHA1, 30 s, 6 digits) for the given instant. */
export function totp(secretBase32: string, at: number = Date.now()): string {
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(Math.floor(at / STEP_MS)));
  const h = createHmac('sha1', base32Decode(secretBase32)).update(counter).digest();
  const o = h[h.length - 1] & 0x0f;
  const code = (h.readUInt32BE(o) & 0x7fffffff) % 1_000_000;
  return String(code).padStart(6, '0');
}

// Keycloak remembers used codes across test processes, so the last used window is kept in a temp file (no secrets in it).
const usedFile = (account: string) => join(tmpdir(), `firstrfp-e2e-otp-${account.replace(/\W/g, '_')}.txt`);
function lastUsed(account: string): number {
  try {
    return Number(readFileSync(usedFile(account), 'utf8')) || 0;
  } catch {
    return 0;
  }
}

/**
 * A code that Keycloak has not seen yet for this account: when the current 30 s window was already used by `account`
 * (Keycloak rejects code reuse), waits for the next window. Also avoids submitting in the last 3 s of a window, so the
 * code is still valid when the server checks it.
 */
export async function nextCode(secretBase32: string, account = 'default'): Promise<string> {
  for (;;) {
    const now = Date.now();
    const win = Math.floor(now / STEP_MS);
    const left = STEP_MS - (now % STEP_MS);
    if (lastUsed(account) >= win || left < 3_000) {
      await new Promise((r) => setTimeout(r, left + 250)); // documented OTP window wait
      continue;
    }
    writeFileSync(usedFile(account), String(win));
    return totp(secretBase32, now);
  }
}
