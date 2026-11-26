import { randomBytes } from 'node:crypto';

/** Unique per run: base36 timestamp plus a random tail. */
export const RUN = `${Date.now().toString(36)}${randomBytes(2).toString('hex')}`;

/** A random password satisfying the realm policy (length >= 12, never the username). */
export function randomPassword(): string {
  return `Pw-${randomBytes(9).toString('base64url')}-9a`;
}

/** Tax IDs must be 5-20 letters/digits; unique per run. */
export function uniqueTaxId(): string {
  return `E2E${Date.now().toString().slice(-9)}${Math.floor(Math.random() * 90 + 10)}`;
}

/** A tiny but genuine-looking PDF (starts with %PDF-1.4; passes the magic-byte check and ClamAV). */
export function pdfBytes(label: string): Buffer {
  const text = label.replace(/[()\\]/g, ' ');
  const stream = `BT /F1 12 Tf 72 720 Td (${text}) Tj ET`;
  const objs = [
    '<< /Type /Catalog /Pages 2 0 R >>',
    '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
    '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>',
    `<< /Length ${stream.length} >>\nstream\n${stream}\nendstream`,
    '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
  ];
  let out = '%PDF-1.4\n';
  const offsets: number[] = [];
  objs.forEach((o, i) => {
    offsets.push(out.length);
    out += `${i + 1} 0 obj\n${o}\nendobj\n`;
  });
  const xref = out.length;
  out += `xref\n0 ${objs.length + 1}\n0000000000 65535 f \n`;
  for (const off of offsets) out += `${String(off).padStart(10, '0')} 00000 n \n`;
  out += `trailer\n<< /Size ${objs.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;
  return Buffer.from(out, 'latin1');
}

/** A 1x1 PNG. */
export function pngBytes(): Buffer {
  return Buffer.from(
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
    'base64',
  );
}

const pad = (n: number) => String(n).padStart(2, '0');
/** Value for an <input type="datetime-local"> in the browser's local time, `ms` from now. */
export function localInput(ms: number): string {
  const d = new Date(Date.now() + ms);
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}
