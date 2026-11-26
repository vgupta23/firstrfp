import { env } from './env';

export interface MailMessage {
  id: string;
  subject: string;
  to: string[];
  text: string;
  html: string;
}

interface Summary {
  ID: string;
  Subject: string;
  To: Array<{ Address: string }>;
}

const base = () => env('E2E_MAILPIT_URL');

async function json<T>(url: string, init?: RequestInit): Promise<T> {
  const res = await fetch(url, init);
  if (!res.ok) throw new Error(`Mailpit ${init?.method ?? 'GET'} ${url} -> ${res.status}`);
  return (await res.json()) as T;
}

/** Deletes every message addressed to `recipient` so later polls cannot match stale mail. */
export async function clearMailFor(recipient: string): Promise<void> {
  const found = await json<{ messages?: Summary[] }>(
    `${base()}/api/v1/search?query=${encodeURIComponent(`to:${recipient}`)}&limit=200`,
  );
  const ids = (found.messages ?? []).map((m) => m.ID);
  if (ids.length === 0) return;
  await fetch(`${base()}/api/v1/messages`, {
    method: 'DELETE',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ IDs: ids }),
  });
}

/** Polls until a message to `recipient` (optionally with a subject matching `subject`) arrives. */
export async function waitForMail(
  recipient: string,
  opts: { subject?: RegExp; timeoutMs?: number } = {},
): Promise<MailMessage> {
  const deadline = Date.now() + (opts.timeoutMs ?? 60_000);
  let last = 'no message';
  while (Date.now() < deadline) {
    const found = await json<{ messages?: Summary[] }>(
      `${base()}/api/v1/search?query=${encodeURIComponent(`to:${recipient}`)}&limit=50`,
    );
    const hit = (found.messages ?? []).find((m) => !opts.subject || opts.subject.test(m.Subject));
    last = (found.messages ?? []).map((m) => m.Subject).join(' | ') || 'no message';
    if (hit) {
      const full = await json<{ ID: string; Subject: string; To: Array<{ Address: string }>; Text: string; HTML: string }>(
        `${base()}/api/v1/message/${hit.ID}`,
      );
      return { id: full.ID, subject: full.Subject, to: full.To.map((t) => t.Address), text: full.Text ?? '', html: full.HTML ?? '' };
    }
    await new Promise((r) => setTimeout(r, 1_000)); // mail polling interval
  }
  throw new Error(`No mail to ${recipient}${opts.subject ? ` with subject ${opts.subject}` : ''} within the timeout (saw: ${last})`);
}

/** The first http(s) link in the message (text body first, HTML href as fallback, HTML entities decoded). */
export function firstLink(m: MailMessage): string {
  const fromText = /https?:\/\/[^\s<>"']+/.exec(m.text);
  if (fromText) return fromText[0];
  const fromHtml = /href="(https?:\/\/[^"]+)"/.exec(m.html);
  if (fromHtml) return fromHtml[1].replaceAll('&amp;', '&');
  throw new Error(`No link in mail "${m.subject}"`);
}
