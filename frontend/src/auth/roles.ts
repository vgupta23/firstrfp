export const SME = 'sme_role';
export const LEGAL = 'legal_role';
export const VENDOR = 'vendor_role';
export const ADMIN = 'admin_role';

/** Internal users who work with RFIs, vendors and the question bank. */
export const STAFF = [SME, LEGAL, ADMIN];

/** Landing page per role; first match wins when a user has several roles. */
export const LANDING_ORDER: ReadonlyArray<readonly [string, string]> = [
  [LEGAL, '/rfis'],
  [SME, '/rfis'],
  [ADMIN, '/admin'],
  [VENDOR, '/vendor'],
];

export function landingFor(roles: string[]): string | null {
  for (const [role, path] of LANDING_ORDER) if (roles.includes(role)) return path;
  return null;
}
