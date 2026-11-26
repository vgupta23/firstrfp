# Colors and theming

Design tokens live in `frontend/src/styles/theme.css` (SPA) and are copied into
`keycloak/themes/firstrfp/login/resources/css/firstrfp.css` (login page; a different origin, so it cannot import the SPA file).
`frontend/src/theme/keycloakTheme.test.ts` fails when the copies drift apart.

## Token roles

| Role | Tokens | Notes |
| --- | --- | --- |
| Primary (blue) | `--primary-50..900`, `--primary-bg`, `--on-primary`, `--link`, `--focus-ring-color` | Primary buttons, links, focus rings, selected tab fill, the "RFP" wordmark. Never orange. |
| Neutrals | `--bg`, `--surface`, `--surface-2`, `--border`, `--border-strong`, `--text`, `--text-muted` | Light: faint warm off-white page, white cards, slate text. Dark: deep navy surfaces. |
| Status | `--success-*`, `--warning-*`, `--danger-*`, `--info-*`, `--badge-neutral-*` | Green approved/submitted, blue published, red errors, slate closed/withdrawn. |
| Warm accent (light only) | `--orange-50..800`, `--accent`, `--accent-strong`, `--accent-soft`, `--accent-wash`, `--accent-border`, `--accent-text`, `--on-accent`, `--accent-sun`, `--hero-warm` | Secondary accent, see below. |

Themes are chosen by `html[data-theme="light" | "dark"]` (set early by `/theme-init.js`, then by `ThemeProvider`); the Keycloak
page follows the OS (`prefers-color-scheme`).

## Where orange is used (light theme only)

1. Active side-nav item: soft orange tint with an orange left bar; the text stays navy.
2. Selected tab: orange underline on the blue tab; a short orange bar under every page title (`h1`).
3. "Needs attention" chips: Legal review (RFI and addendum), response draft, open clarification, vendor documents submitted.
   Published stays blue, approved/submitted green, closed/withdrawn slate.
4. Secondary call to action `.btn-accent` (filled burnt orange, white text): "Register your company as a supplier" (landing and
   Keycloak login) and "Add question". Primary actions such as Sign in and New RFI stay blue.
5. Hero banner gradient ends in warm orange; the sun disc and the logo sun are orange.
6. Summary cards with a 3px orange top rule (`.panel-accent`): company summary and the Legal vendor detail card only.
7. Tables: warm tint on row hover and an orange-tinted header bottom border.

Left blue on purpose: primary buttons, links, focus rings, form controls, the selected tab fill, the wordmark, informational banners.

## Dark theme

Dark is unchanged by the accent: every rule that paints orange is scoped to `html:not([data-theme="dark"])` (SPA) or
`@media not (prefers-color-scheme: dark)` (Keycloak), and the dark token blocks define no orange tokens. Tests in
`contrast.test.ts` and `keycloakTheme.test.ts` assert this.

## Contrast guarantees

Checked by Vitest from the CSS tokens (WCAG 2.x): orange text (`--accent-text`) on white, page background, chip tint and row hover
>= 4.5:1; white on the filled orange button (`--accent-strong`, also its hover) >= 4.5:1; navy text on the active nav tint >= 4.5:1;
orange bars and underlines (`--accent`) >= 3:1 against white and the page background; all pre-existing pairs unchanged. Orange never
carries meaning alone: chips keep their text label and the nav item stays bold.
