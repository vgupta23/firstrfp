import { useEffect, useState } from 'react';

/** "closes in 2 days 3 h" style text computed from the deadline; a passed deadline reads "closed". */
export function countdownText(closeAt: string | null | undefined, now: number): string | null {
  if (!closeAt) return null;
  const end = new Date(closeAt).getTime();
  if (Number.isNaN(end)) return null;
  const mins = Math.floor((end - now) / 60_000);
  if (mins <= 0) return 'closed';
  const days = Math.floor(mins / 1440);
  const hours = Math.floor((mins % 1440) / 60);
  if (days > 0) return `closes in ${days} ${days === 1 ? 'day' : 'days'} ${hours} h`;
  if (hours > 0) return `closes in ${hours} h ${mins % 60} min`;
  return `closes in ${mins} min`;
}

/** Re-renders at most once a minute. */
export function useNow(): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), 60_000);
    return () => clearInterval(t);
  }, []);
  return now;
}

export function Countdown({ closeAt }: { closeAt: string | null | undefined }) {
  const now = useNow();
  const text = countdownText(closeAt, now);
  return text ? <span className="muted">({text})</span> : null;
}
