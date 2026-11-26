import { useId } from 'react';

interface Props {
  /** Pixel size of the square mark. */
  size?: number;
  showWordmark?: boolean;
  /** 'inverse' = light wordmark for use on the blue hero strips. */
  variant?: 'default' | 'inverse';
}

export const TAGLINE = 'Where buyers and suppliers meet';

/** FirstRFP mark: layered dune ridges under a sand sun, in a rounded badge. Colours come from theme.css variables. */
export function Logo({ size = 36, showWordmark = false, variant = 'default' }: Props) {
  const uid = useId().replace(/[^a-zA-Z0-9]/g, '');
  const sky = `sky${uid}`;
  const clip = `clip${uid}`;
  const mark = (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 64 64"
      width={size}
      height={size}
      role="img"
      aria-label="FirstRFP"
    >
      <title>FirstRFP</title>
      <defs>
        <linearGradient id={sky} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0" style={{ stopColor: 'var(--logo-sky-top, #0f2557)' }} />
          <stop offset="1" style={{ stopColor: 'var(--logo-sky-bottom, #3f78e6)' }} />
        </linearGradient>
        <clipPath id={clip}>
          <rect width="64" height="64" rx="15" />
        </clipPath>
      </defs>
      <g clipPath={`url(#${clip})`}>
        <rect width="64" height="64" fill={`url(#${sky})`} />
        <circle cx="42" cy="22" r="8.5" style={{ fill: 'var(--logo-sun, #f0c77a)' }} />
        <path d="M0 40 C10 30 20 31 30 37 C40 43 52 33 64 30 L64 64 L0 64Z" style={{ fill: 'var(--logo-ridge-back, #9cc4ff)' }} />
        <path d="M0 48 C12 40 22 42 34 48 C44 53 54 44 64 42 L64 64 L0 64Z" style={{ fill: 'var(--logo-ridge-mid, #5f9bf5)' }} />
        <path d="M0 56 C14 51 26 53 38 57 C48 60 58 54 64 53 L64 64 L0 64Z" style={{ fill: 'var(--logo-ridge-front, #1c3f9e)' }} />
      </g>
    </svg>
  );
  return (
    <span className={`logo${variant === 'inverse' ? ' logo-inverse' : ''}`}>
      {mark}
      {showWordmark && (
        <span className="logo-text">
          <span className="logo-name">
            First<span className="logo-rfp">RFP</span>
          </span>
          <span className="logo-tagline">{TAGLINE}</span>
        </span>
      )}
    </span>
  );
}
