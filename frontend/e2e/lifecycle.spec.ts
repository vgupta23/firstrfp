import { test, expect, type Browser, type BrowserContext, type Page } from '@playwright/test';
import { readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { loginAs } from './support/auth';
import { guardContext, type ConsoleGuard } from './support/console';
import { RUN, localInput, pdfBytes, randomPassword, uniqueTaxId } from './support/data';
import { completeRequiredActions } from './support/keycloak';
import { clearMailFor, firstLink, waitForMail } from './support/mailpit';

/*
 * Scenarios B-G share ONE serial lifecycle (one vendor, one RFI) in this file; the shared state lives in the
 * `S` object below (the tests run in order in a single worker, so no state file is needed). The vendor, sme and
 * legal each keep ONE browser context for the whole file (each logs in once; Keycloak rejects TOTP code reuse).
 * Exactly ONE vendor registration happens per run (the registration endpoint allows 5 per hour per IP).
 */

type Role = 'vendor' | 'sme' | 'legal';
const RFI_NUMBER = /RFI-\d{4}-\d{4}/;

const S = {
  email: `e2e-vendor-${RUN}@example.test`,
  password: randomPassword(),
  legalName: `E2E Vendor ${RUN} LLC`,
  taxId: uniqueTaxId(),
  // bank questions (unique per run so the picker search finds exactly these)
  qPlain: `Plain answer ${RUN}`,
  qFormula: `Formula answer ${RUN}`,
  qFile: `Evidence file ${RUN}`,
  rfiTitle: `E2E RFI ${RUN}`,
  rfiUrl: '',
  rfiNumber: '',
  plainAnswer: `Our approach for ${RUN} is modular`,
  formulaAnswer: '=HYPERLINK("http://evil","x")',
};

// Debug aid only (documented in the README): E2E_RESUME=1 reuses the vendor of the previous run (kept in the OS temp
// dir, never in the repo) and skips B and C, so iterating on D-G does not burn registrations.
const RESUME = process.env.E2E_RESUME === '1';
const STATE_FILE = join(tmpdir(), 'firstrfp-e2e-vendor.json');
if (RESUME) Object.assign(S, JSON.parse(readFileSync(STATE_FILE, 'utf8')));

const ctxs = {} as Record<Role, BrowserContext>;
const pages = {} as Record<Role, Page>;
const guards = {} as Record<Role, ConsoleGuard>;
const dialogs = [] as string[];
const loggedIn = new Set<Role>();
let browserRef: Browser;

async function open(role: Role): Promise<Page> {
  if (!pages[role]) {
    ctxs[role] = await browserRef.newContext({ colorScheme: 'light', viewport: { width: 1280, height: 900 } });
    guards[role] = guardContext(ctxs[role], role);
    const p = await ctxs[role].newPage();
    p.on('dialog', (d) => {
      dialogs.push(d.message());
      void d.accept();
    });
    pages[role] = p;
  }
  return pages[role];
}

/** The actor's page, signed in (once per run). The vendor account only exists after scenario B. */
async function as(role: Role): Promise<Page> {
  const p = await open(role);
  if (!loggedIn.has(role)) {
    if (role === 'vendor') await loginAs(p, S.email, { password: S.password });
    else await loginAs(p, role, { otp: true });
    loggedIn.add(role);
  }
  return p;
}

const go = async (p: Page, path: string) => {
  await p.goto(path);
  await expect(p.locator('.topbar')).toBeVisible();
};

test.describe.configure({ mode: 'serial' });

test.beforeAll(async ({ browser }) => {
  browserRef = browser;
  if (!RESUME) await clearMailFor(S.email);
});

test.afterEach(async ({}, testInfo) => {
  if (testInfo.status !== testInfo.expectedStatus) {
    for (const [role, p] of Object.entries(pages)) {
      await testInfo.attach(`${role}-${testInfo.title.slice(0, 20)}.png`, {
        body: await p.screenshot({ fullPage: true }).catch(() => Buffer.from('')),
        contentType: 'image/png',
      });
      await testInfo.attach(`${role}-url.txt`, { body: p.url() });
    }
  }
  const fatal = Object.values(guards).flatMap((g) => g.drain());
  expect(fatal, 'CSP violations / unhandled page errors').toEqual([]);
});

test.afterAll(async () => {
  for (const c of Object.values(ctxs)) await c.close();
});

// ---------------------------------------------------------------- helpers shared by D and G

async function createBankQuestion(p: Page, json: object, category: string) {
  await go(p, '/bank');
  await p.getByRole('button', { name: 'Add question' }).click();
  await p.getByLabel('Edit category').fill(category);
  await p.getByLabel('Question JSON').fill(JSON.stringify(json, null, 2));
  await p.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(p.getByLabel('Question JSON')).toBeHidden();
}

async function newRfi(p: Page, title: string, closeInMs: number): Promise<{ url: string; number: string }> {
  await go(p, '/rfis');
  await p.getByRole('button', { name: 'New RFI' }).click();
  const form = p.getByRole('form', { name: 'New RFI' });
  await form.getByLabel('Title').fill(title);
  await form.getByLabel('Description').fill(`End-to-end test RFI ${RUN}`);
  await form.getByLabel(/Close date/).fill(localInput(closeInMs));
  await form.getByRole('button', { name: 'Create' }).click();
  await expect(p).toHaveURL(/\/rfis\/[0-9a-f-]{36}$/);
  await expect(p.getByRole('heading', { name: title })).toBeVisible();
  const number = RFI_NUMBER.exec(await p.locator('section.builder').innerText())![0];
  return { url: new URL(p.url()).pathname, number };
}

const statusBadge = (p: Page) => p.locator('section.builder .badge').first();

/** Adds the bank questions whose titles contain the run id through the picker. */
async function addFromBank(p: Page, titles: string[]) {
  const picker = p.getByRole('region', { name: 'Question bank' });
  await picker.getByLabel('Search').fill(RUN);
  for (const t of titles) await picker.getByRole('checkbox', { name: t }).check();
  await picker.getByRole('button', { name: /^Add selected/ }).click();
  await expect(p.getByRole('region', { name: 'Questions' })).toContainText(titles[0].split(' ')[0]);
}

async function workflow(p: Page, button: string, next: string) {
  await p.getByRole('button', { name: button, exact: true }).click();
  await expect(statusBadge(p)).toHaveText(next);
}

// ---------------------------------------------------------------- B. registration

test('B. vendor registers, sets a password through the e-mail link and sees the REGISTERED dashboard', async ({ browser }) => {
  test.skip(RESUME, 'E2E_RESUME=1: reusing the vendor of the previous run');
  test.setTimeout(180_000);
  browserRef = browser;
  const anon = await browser.newContext();
  const guard = guardContext(anon);
  const page = await anon.newPage();
  await page.goto('/register');
  await page.getByLabel(/^Legal business name/).fill(S.legalName);
  await page.getByLabel(/^Entity type/).selectOption('LLC');
  await page.getByLabel(/^Tax ID/).fill(S.taxId);
  await page.getByLabel(/^Registered address line 1/).fill('1 Main St');
  await page.getByLabel(/^Registered address city/).fill('Springfield');
  await page.getByLabel(/^Registered address state/).fill('IL');
  await page.getByLabel(/^Registered address postal code/).fill('62701');
  await page.getByLabel(/^Registered address country/).fill('US');
  await page.getByLabel(/^Owner 1 name/).fill('Ann Owner');
  await page.getByLabel(/^Owner 1 title/).fill('CEO');
  await page.getByLabel(/^Owner 1 ownership %/).fill('100');
  await page.getByLabel(/^First name/).fill('Cora');
  await page.getByLabel(/^Last name/).fill('Authority');
  await page.getByLabel(/^Job title/).fill('CFO');
  await page.getByLabel(/^Phone/).fill('+1 555 0100');
  await page.getByLabel(/^Email/).fill(S.email);
  await page.getByRole('button', { name: 'Register', exact: true }).click();
  await expect(page.getByRole('status')).toHaveText('Check your email to verify your address and set your password.');

  const mail = await waitForMail(S.email, { timeoutMs: 90_000 });
  const link = firstLink(mail);
  expect(new URL(link).host).toBe('localhost:8180');
  await completeRequiredActions(page, link, S.password);
  expect(guard.drain(), 'CSP/page errors on the registration + Keycloak pages').toEqual([]);
  await anon.close();

  writeFileSync(STATE_FILE, JSON.stringify({ email: S.email, password: S.password, legalName: S.legalName, taxId: S.taxId }));
  const v = await as('vendor');
  await go(v, '/vendor');
  await expect(v.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
  await expect(v.getByText(/Complete your profile and upload your NDA and credit-check documents/)).toBeVisible();
  const disabled = v.getByRole('navigation', { name: 'Main' }).locator('.nav-disabled');
  await expect(disabled).toHaveText('Active RFIs');
  await expect(disabled).toHaveAttribute('aria-disabled', 'true');
  await expect(v.getByRole('link', { name: 'Active RFIs' })).toHaveCount(0);
  await v.goto('/vendor/rfis');
  await expect(v).toHaveURL(/\/vendor$/);
  await go(v, '/vendor/profile');
  await expect(v.locator('section[aria-label="Company summary"] .badge')).toHaveText('Registered');
});

// ---------------------------------------------------------------- C. vetting

test('C. vendor uploads documents, Legal downloads and qualifies, vendor becomes QUALIFIED', async () => {
  test.skip(RESUME, 'E2E_RESUME=1: the vendor is already qualified');
  test.setTimeout(180_000);
  const v = await as('vendor');
  await go(v, '/vendor/profile');
  const docs = v.getByRole('region', { name: 'Documents' });

  // curated client-side rejections
  const attempt = async (name: string, mimeType: string, buffer: Buffer) => {
    await docs.getByLabel(/^File \(/).setInputFiles({ name, mimeType, buffer });
    await docs.getByRole('button', { name: 'Upload' }).click();
  };
  await attempt('notes.txt', 'text/plain', Buffer.from('hello'));
  await expect(docs.getByRole('alert')).toHaveText('Only PDF, PNG or JPG files are accepted.');
  await attempt('invoice.exe', 'application/pdf', pdfBytes('x'));
  await expect(docs.getByRole('alert')).toHaveText('Only PDF, PNG or JPG files are accepted.');
  await attempt('fake.pdf', 'application/pdf', Buffer.from('MZ\u0090\u0000 this is not a pdf'));
  await expect(docs.getByRole('alert')).toContainText('The file was rejected: it must be a genuine PDF, PNG or JPG.');

  const ndaBytes = pdfBytes(`NDA ${RUN}`);
  await docs.getByLabel('Document type').selectOption('NDA');
  await attempt(`nda-${RUN}.pdf`, 'application/pdf', ndaBytes);
  await expect(docs.getByRole('cell', { name: `nda-${RUN}.pdf` })).toBeVisible({ timeout: 60_000 }); // ClamAV scan runs
  await expect(docs.getByText('NDA: ✓ uploaded')).toBeVisible();
  await docs.getByLabel('Document type').selectOption('CREDIT_CHECK');
  await attempt(`credit-${RUN}.pdf`, 'application/pdf', pdfBytes(`Credit ${RUN}`));
  await expect(docs.getByRole('cell', { name: `credit-${RUN}.pdf` })).toBeVisible({ timeout: 60_000 });
  await expect(v.locator('section[aria-label="Company summary"] .badge')).toHaveText('Documents submitted');

  // Legal reviews
  const l = await as('legal');
  await go(l, '/vendors');
  await expect(l.getByLabel('Status')).toHaveValue('DOCS_SUBMITTED');
  await l.getByRole('button', { name: `Review ${S.legalName}` }).click();
  await expect(l.getByRole('heading', { name: new RegExp(S.legalName) })).toBeVisible();
  const item = l.locator('li', { hasText: `nda-${RUN}.pdf` });
  const [download] = await Promise.all([l.waitForEvent('download'), item.getByRole('button', { name: 'Download' }).click()]);
  const got = await (await import('node:fs/promises')).readFile((await download.path())!);
  expect(download.suggestedFilename()).toBe(`nda-${RUN}.pdf`);
  expect(got.equals(ndaBytes), 'downloaded NDA bytes equal the uploaded bytes').toBe(true);
  await l.getByLabel('Decision note').fill('E2E qualification');
  await l.getByRole('button', { name: 'Qualify', exact: true }).click();
  await expect(l.getByRole('heading', { name: new RegExp(S.legalName) }).locator('.badge')).toHaveText('QUALIFIED');
  await expect(l.getByText('Qualified until', { exact: true }).first()).toBeVisible();

  // vendor sees it after a refresh
  await go(v, '/vendor');
  await expect(v.getByText(/You are qualified - valid until/)).toBeVisible();
  await expect(v.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Active RFIs' })).toBeVisible();
  await waitForMail(S.email, { subject: /qualified/i });
});

// ---------------------------------------------------------------- D. authoring and approval

test('D. SME authors an RFI, Legal returns it once and approves, SME publishes', async () => {
  test.setTimeout(240_000);
  const p = await as('sme');
  await createBankQuestion(p, { type: 'text', name: `q_plain_${RUN}`, title: S.qPlain }, `e2e-${RUN}`);
  await createBankQuestion(p, { type: 'text', name: `q_formula_${RUN}`, title: S.qFormula }, `e2e-${RUN}`);
  await createBankQuestion(p, { type: 'file', name: `q_file_${RUN}`, title: S.qFile }, `e2e-${RUN}`);

  const created = await newRfi(p, S.rfiTitle, 7 * 24 * 3600_000);
  S.rfiUrl = created.url;
  S.rfiNumber = created.number;
  expect(S.rfiNumber).toMatch(/^RFI-\d{4}-\d{4}$/);
  await expect(statusBadge(p)).toHaveText('Draft');
  await expect(p.locator('.svc-creator').first()).toBeVisible({ timeout: 45_000 }); // SurveyJS Creator smoke
  await addFromBank(p, [S.qPlain, S.qFormula, S.qFile]);
  await expect(p.getByRole('button', { name: 'Save', exact: true })).toBeDisabled(); // adding persisted, nothing unsaved
  await workflow(p, 'Submit for Legal review', 'Legal review');

  const l = await as('legal');
  await go(l, S.rfiUrl);
  await l.getByLabel('Return comment').fill(`Please tighten the scope (${RUN})`);
  await l.getByRole('button', { name: 'Return to SME' }).click();
  await expect(statusBadge(l)).toHaveText('Draft');

  await go(p, S.rfiUrl);
  await expect(p.getByRole('status', { name: 'Returned by Legal' })).toContainText(`Please tighten the scope (${RUN})`);
  await workflow(p, 'Submit for Legal review', 'Legal review');

  await go(l, S.rfiUrl);
  await workflow(l, 'Approve', 'Approved');

  await go(p, S.rfiUrl);
  await expect(statusBadge(p)).toHaveText('Approved');
  await workflow(p, 'Publish', 'Published');
  await expect(p.getByText(S.rfiNumber).first()).toBeVisible();

  const mail = await waitForMail(S.email, { subject: new RegExp(`${S.rfiNumber}.*published`, 'i') });
  expect(mail.text).toContain(S.rfiNumber);
});

// ---------------------------------------------------------------- E. response lifecycle

const answerInput = (p: Page, title: string) =>
  p.locator('.sd-question', { hasText: title }).locator('input[type=text], textarea').first();

async function fieldValues(p: Page): Promise<string> {
  return p.evaluate(
    () =>
      [...document.querySelectorAll('input,textarea')].map((e) => (e as HTMLInputElement).value).join('|') +
      document.body.innerText,
  );
}

test('E. vendor drafts, submits, SME sees and exports it, vendor revises, withdraws and re-submits', async () => {
  test.setTimeout(300_000);
  const v = await as('vendor');
  await go(v, '/vendor/rfis');
  const row = v.getByRole('row', { name: new RegExp(S.rfiNumber) });
  await expect(row).toContainText(/closes in \d+ days?/);
  await expect(row).toContainText('Not yet');
  await row.getByRole('link', { name: S.rfiTitle }).click();
  await expect(v.getByRole('heading', { name: S.rfiTitle })).toBeVisible();

  await answerInput(v, S.qPlain).fill(S.plainAnswer);
  await answerInput(v, S.qFormula).fill(S.formulaAnswer);
  await v.getByRole('button', { name: 'Save draft' }).click();
  await expect(v.getByRole('status').filter({ hasText: 'Draft saved.' })).toBeVisible();

  // SME must not see a draft
  const s = await as('sme');
  await go(s, `${S.rfiUrl}/responses`);
  await expect(s.getByText('No responses yet')).toBeVisible();

  // optional file answer through the survey file question
  // (SurveyJS ignores setInputFiles on its hidden input; the real file chooser behind the "Select File" label works)
  const fileQ = v.locator('.sd-question', { hasText: S.qFile });
  const [chooser] = await Promise.all([v.waitForEvent('filechooser'), fileQ.locator('label.sd-file__choose-btn').click()]);
  await chooser.setFiles({ name: `evidence-${RUN}.pdf`, mimeType: 'application/pdf', buffer: pdfBytes(`E ${RUN}`) });
  await expect(fileQ.getByText(`evidence-${RUN}.pdf`).first()).toBeVisible({ timeout: 60_000 });

  dialogs.length = 0;
  await v.getByRole('button', { name: 'Submit response' }).click();
  await expect(v.getByRole('status').filter({ hasText: /^Response submitted .+\d{4}/ })).toBeVisible({ timeout: 30_000 });
  expect(dialogs.join('\n')).toMatch(/Submit your response\?/);
  await expect(v.locator('.badge-response-submitted').first()).toContainText(/^Submitted /);
  await waitForMail(S.email, { subject: new RegExp(`Response received for ${S.rfiNumber}`) });

  // SME sees the vendor row and the answers
  await go(s, `${S.rfiUrl}/responses`);
  const vrow = s.getByRole('row', { name: new RegExp(S.legalName) });
  await expect(vrow).toBeVisible();
  await s.getByRole('button', { name: `View response from ${S.legalName}` }).click();
  await expect.poll(() => fieldValues(s), { timeout: 30_000 }).toContain(S.plainAnswer);

  // CSV export: BOM, vendor name, answer, formula neutralised
  const [csvDl] = await Promise.all([s.waitForEvent('download'), s.getByRole('button', { name: 'Export CSV' }).click()]);
  const csv = await (await import('node:fs/promises')).readFile((await csvDl.path())!);
  expect([...csv.subarray(0, 3)], 'UTF-8 BOM').toEqual([0xef, 0xbb, 0xbf]);
  const text = csv.toString('utf8');
  expect(text).toContain(S.legalName);
  expect(text).toContain(S.plainAnswer);
  expect(text).toContain(`'=HYPERLINK`);
  expect(text, 'no cell may start with a bare formula').not.toMatch(/(^|[,"\n])=HYPERLINK/);
  const [xlsxDl] = await Promise.all([s.waitForEvent('download'), s.getByRole('button', { name: 'Export Excel' }).click()]);
  const xlsx = await (await import('node:fs/promises')).readFile((await xlsxDl.path())!);
  expect(xlsx.subarray(0, 2).toString('latin1'), 'xlsx is a zip').toBe('PK');
  expect(xlsx.length).toBeGreaterThan(1000);

  // revise and re-submit
  await go(v, `/vendor/rfis/${S.rfiUrl.split('/').pop()}`);
  const revised = `${S.plainAnswer} - revised`;
  await answerInput(v, S.qPlain).fill(revised);
  await answerInput(v, S.qPlain).blur(); // SurveyJS commits text answers on blur
  await expect(v.getByText('You have unsubmitted changes. Submit your response to share them.')).toBeVisible();
  await v.getByRole('button', { name: 'Submit response' }).click();
  await expect(v.getByRole('status').filter({ hasText: /^Response submitted/ })).toBeVisible({ timeout: 30_000 });

  // withdraw and submit again
  dialogs.length = 0;
  await v.getByRole('button', { name: 'Withdraw' }).click();
  await expect(v.getByRole('status').filter({ hasText: 'Response withdrawn.' })).toBeVisible({ timeout: 30_000 });
  expect(dialogs.join('\n')).toMatch(/Withdraw your response\?/);
  await expect(v.locator('.badge-response-withdrawn').first()).toHaveText('Withdrawn');
  await go(s, `${S.rfiUrl}/responses`);
  await expect(s.getByText('No responses yet')).toBeVisible();
  await v.getByRole('button', { name: 'Submit response' }).click();
  await expect(v.getByRole('status').filter({ hasText: /^Response submitted/ })).toBeVisible({ timeout: 30_000 });
});

// ---------------------------------------------------------------- F. clarification and addendum

test('F. clarification is answered anonymously; addendum moves the deadline', async () => {
  test.setTimeout(240_000);
  const v = await as('vendor');
  const s = await as('sme');
  const l = await as('legal');
  const vendorRfi = `/vendor/rfis/${S.rfiUrl.split('/').pop()}`;
  await go(v, vendorRfi);
  const askPanel = v.getByRole('region', { name: 'Clarifications' });
  const secret = `Acme-private-${RUN}`;
  await askPanel.getByLabel('Your question').fill(`We at ${S.legalName} (${secret}) ask: is subcontracting allowed?`);
  await askPanel.getByRole('button', { name: 'Ask question' }).click();
  await expect(askPanel.getByRole('list', { name: 'Your questions' })).toContainText('subcontracting');

  await go(s, S.rfiUrl);
  const sPanel = s.getByRole('region', { name: 'Clarifications' });
  await expect(sPanel).toContainText(S.legalName);
  await sPanel.getByRole('button', { name: 'Answer clarification 1' }).click();
  const publicQ = `Is subcontracting allowed? (${RUN})`;
  await sPanel.getByLabel('Public question text').fill(publicQ);
  await sPanel.getByLabel('Answer', { exact: true }).fill('Yes, with prior written approval.');
  await sPanel.getByRole('button', { name: 'Publish answer' }).click();
  await expect(sPanel.getByText('Answered', { exact: true }).first()).toBeVisible();

  await go(v, vendorRfi);
  const published = v.getByRole('list', { name: 'Published questions and answers' });
  await expect(published).toContainText(publicQ);
  await expect(published).toContainText('Yes, with prior written approval.');
  const pubText = await published.innerText();
  expect(pubText).not.toContain(S.legalName);
  expect(pubText).not.toContain(secret);
  expect(pubText).not.toContain(S.email);
  await waitForMail(S.email, { subject: new RegExp(`Clarification published for ${S.rfiNumber}`) });

  // addendum with a new deadline: draft -> Legal review -> approved
  await go(s, S.rfiUrl);
  const addenda = s.getByRole('region', { name: 'Addenda' });
  const newClose = localInput(14 * 24 * 3600_000);
  await addenda.getByLabel('Title').fill(`Scope change ${RUN}`);
  await addenda.getByLabel('Text').fill('The deadline is extended by one week.');
  await addenda.getByLabel('New response deadline (optional)').fill(newClose);
  await addenda.getByRole('button', { name: 'Create addendum' }).click();
  await expect(addenda).toContainText(`Addendum 1: Scope change ${RUN}`);
  await addenda.getByRole('button', { name: 'Submit for Legal review' }).click();
  await expect(addenda.getByText('In Legal review')).toBeVisible();

  await go(l, S.rfiUrl);
  await l.getByRole('button', { name: 'Approve addendum 1' }).click();
  await expect(l.getByRole('region', { name: 'Addenda' }).getByText('Published', { exact: true }).first()).toBeVisible();

  await go(v, vendorRfi);
  const vAddenda = v.getByRole('region', { name: 'Addenda' });
  await expect(vAddenda).toContainText(`Addendum 1: Scope change ${RUN}`);
  await expect(vAddenda).toContainText('New response deadline:');
  await expect(v.getByText(/Deadline: .*\(closes in 1[34] days/).first()).toBeVisible();
  await waitForMail(S.email, { subject: new RegExp(`Addendum 1 for ${S.rfiNumber}`) });
});

// ---------------------------------------------------------------- G. deadline auto-close

test('G. an RFI with a near deadline is closed by the backend job; the vendor can no longer save', async () => {
  test.setTimeout(420_000);
  const s = await as('sme');
  const l = await as('legal');
  const v = await as('vendor');
  const title = `E2E closing RFI ${RUN}`;
  const created = await newRfi(s, title, 110_000);
  await addFromBank(s, [S.qPlain]);
  await workflow(s, 'Submit for Legal review', 'Legal review');
  await go(l, created.url);
  await workflow(l, 'Approve', 'Approved');
  await go(s, created.url);
  await workflow(s, 'Publish', 'Published');

  const id = created.url.split('/').pop();
  await go(v, `/vendor/rfis/${id}`);
  await expect(v.getByRole('heading', { name: title })).toBeVisible();
  await answerInput(v, S.qPlain).fill('late answer');

  // the backend job runs every 60 s
  await expect(async () => {
    await go(s, '/rfis');
    await s.getByRole('tab', { name: 'History' }).click();
    const r = s.getByRole('row', { name: new RegExp(created.number) });
    await expect(r).toContainText('Closed', { timeout: 3_000 });
  }).toPass({ timeout: 4 * 60_000, intervals: [10_000] });

  await v.getByRole('button', { name: 'Save draft' }).click().catch(() => undefined);
  // either the 409 message appeared, or the page already became read-only
  await expect(
    v.getByText(/closed; your response can no longer be changed|This RFI is closed|deadline has passed/).first(),
  ).toBeVisible();
  await v.reload();
  await expect(v.getByRole('button', { name: 'Save draft' })).toHaveCount(0);
});
