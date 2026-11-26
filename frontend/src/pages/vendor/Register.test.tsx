import { render, screen } from '@testing-library/react';
import { ThemeProvider } from '../../theme/ThemeProvider';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as vendorApi from '../../api/vendor';
import { routerFuture } from '../../routerFuture';
import { authValue, WithAuth } from '../../auth/testUtils';
import { Register } from '../Register';

vi.mock('../../api/vendor', async (orig) => ({
  ...(await orig<typeof import('../../api/vendor')>()),
  registerVendor: vi.fn(),
}));

const CONFIRMATION = /check your email to verify your address and set your password/i;
type User = ReturnType<typeof userEvent.setup>;

function renderRegister() {
  return render(
    <ThemeProvider><MemoryRouter future={routerFuture}>
      <Register />
    </MemoryRouter></ThemeProvider>,
  );
}

const type = (user: User, label: RegExp, text: string) => user.type(screen.getByLabelText(label), text);

async function fillValid(user: User) {
  await type(user, /^Legal business name/, '  Acme Ltd ');
  await user.selectOptions(screen.getByLabelText(/^Entity type/), 'LLC');
  await type(user, /^Tax ID/, '12-3456789');
  await type(user, /^Registered address line 1/, '1 Main St');
  await type(user, /^Registered address city/, 'Springfield');
  await type(user, /^Registered address state/, 'IL');
  await type(user, /^Registered address postal code/, '62701');
  await type(user, /^Registered address country/, 'US');
  await type(user, /^Owner 1 name/, 'Ann Owner');
  await type(user, /^Owner 1 title/, 'CEO');
  await type(user, /^Owner 1 ownership %/, '60');
  await type(user, /^First name/, 'Cora');
  await type(user, /^Last name/, 'Authority');
  await type(user, /^Job title/, 'CFO');
  await type(user, /^Phone/, '+1 555 0100');
  await type(user, /^Email/, 'cora@acme.example');
}

beforeEach(() => vi.clearAllMocks());

describe('Register', () => {
  it('register_showsSameConfirmation_onSuccessAndOnConflict', async () => {
    const texts: string[] = [];
    for (let i = 0; i < 2; i++) {
      // the backend answers 202 both for a new and for an already-registered email
      vi.mocked(vendorApi.registerVendor).mockResolvedValue(undefined);
      const user = userEvent.setup();
      const { container, unmount } = renderRegister();
      await fillValid(user);
      await user.click(screen.getByRole('button', { name: /^register$/i }));
      expect(await screen.findByRole('status')).toHaveTextContent(CONFIRMATION);
      texts.push(container.textContent ?? '');
      unmount();
    }
    expect(texts[0]).toBe(texts[1]);
    expect(vendorApi.registerVendor).toHaveBeenCalledTimes(2);
    const sent = vi.mocked(vendorApi.registerVendor).mock.calls[0]![0];
    expect(sent).toMatchObject({
      legalName: 'Acme Ltd',
      entityType: 'LLC',
      taxId: '12-3456789',
      mailingAddress: undefined,
      owners: [{ name: 'Ann Owner', title: 'CEO', ownershipPercent: 60 }],
      competentAuthority: { firstName: 'Cora', email: 'cora@acme.example' },
    });
  });

  it('register_blocksSubmit_whenOwnershipExceeds100', async () => {
    const user = userEvent.setup();
    renderRegister();
    await fillValid(user);
    await user.click(screen.getByRole('button', { name: /add owner/i }));
    await type(user, /^Owner 2 name/, 'Bob');
    await type(user, /^Owner 2 title/, 'COO');
    await type(user, /^Owner 2 ownership %/, '50');
    expect(screen.getByText(/total ownership: 110%/i)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /^register$/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/total at most 100/i);
    expect(vendorApi.registerVendor).not.toHaveBeenCalled();
    expect(screen.getByRole('alert')).toHaveFocus(); // no single field to focus: the summary gets focus
  });

  it('shows a polite try-later message on 429', async () => {
    vi.mocked(vendorApi.registerVendor).mockRejectedValue(new vendorApi.RegistrationError(429, 'x'));
    const user = userEvent.setup();
    renderRegister();
    await fillValid(user);
    await user.click(screen.getByRole('button', { name: /^register$/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/too many attempts.*try again later/i);
    expect(screen.queryByText(CONFIRMATION)).toBeNull();
  });

  it('shows field errors on 400 and a generic error on 5xx', async () => {
    vi.mocked(vendorApi.registerVendor).mockRejectedValueOnce(
      new vendorApi.RegistrationError(400, 'x', ['competentAuthority.email']),
    );
    const user = userEvent.setup();
    renderRegister();
    await fillValid(user);
    await user.click(screen.getByRole('button', { name: /^register$/i }));
    expect(await screen.findByText(/please check this value/i)).toBeInTheDocument();
    vi.mocked(vendorApi.registerVendor).mockRejectedValueOnce(new vendorApi.RegistrationError(503, 'x'));
    await user.click(screen.getByRole('button', { name: /^register$/i }));
    expect(await screen.findByText(/something went wrong.*try again/i)).toBeInTheDocument();
  });

  it('shows a generic message for a 400 without field names', async () => {
    vi.mocked(vendorApi.registerVendor).mockRejectedValue(new vendorApi.RegistrationError(400, 'x'));
    const user = userEvent.setup();
    renderRegister();
    await fillValid(user);
    await user.click(screen.getByRole('button', { name: /^register$/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/the form could not be processed/i);
  });

  it('disables the submit button while a request is in flight', async () => {
    let resolve!: () => void;
    vi.mocked(vendorApi.registerVendor).mockReturnValue(new Promise<void>((r) => (resolve = r)));
    const user = userEvent.setup();
    renderRegister();
    await fillValid(user);
    const button = screen.getByRole('button', { name: /^register$/i });
    await user.click(button);
    expect(button).toBeDisabled();
    await user.click(button);
    expect(vendorApi.registerVendor).toHaveBeenCalledTimes(1);
    resolve();
    expect(await screen.findByRole('status')).toHaveTextContent(CONFIRMATION);
  });

  it('mailing address follows "same as registered" and is sent only when different', async () => {
    vi.mocked(vendorApi.registerVendor).mockResolvedValue(undefined);
    const user = userEvent.setup();
    renderRegister();
    await fillValid(user);
    expect(screen.queryByLabelText(/^Mailing address line 1/)).toBeNull();
    await user.click(screen.getByLabelText(/same as registered/i));
    await type(user, /^Mailing address line 1/, 'PO Box 9');
    await type(user, /^Mailing address city/, 'Shelbyville');
    await type(user, /^Mailing address state/, 'IL');
    await type(user, /^Mailing address postal code/, '62565');
    await type(user, /^Mailing address country/, 'US');
    await user.click(screen.getByRole('button', { name: /^register$/i }));
    await screen.findByRole('status');
    expect(vi.mocked(vendorApi.registerVendor).mock.calls[0]![0].mailingAddress).toMatchObject({ line1: 'PO Box 9' });
  });

  it('keeps the tax ID masked and not auto-completed, and validates required fields', async () => {
    const user = userEvent.setup();
    renderRegister();
    const tax = screen.getByLabelText(/^Tax ID/);
    expect(tax).toHaveAttribute('type', 'password');
    expect(tax).toHaveAttribute('autocomplete', 'off');
    await user.click(screen.getByRole('button', { name: /^register$/i }));
    expect(screen.getByRole('alert')).toHaveTextContent(/legal business name is required/i);
    expect(screen.getByLabelText(/^Legal business name/)).toHaveFocus();
    expect(screen.getByLabelText(/^Entity type/)).toHaveAttribute('aria-describedby');
    expect(screen.getByLabelText(/^Tax ID/)).toHaveAccessibleDescription(/stored encrypted.*tax id is required/i);
    expect(vendorApi.registerVendor).not.toHaveBeenCalled();
    expect(screen.getByText(/single person authorised to respond/i)).toBeInTheDocument();
  });
});

describe('Register: links for registered visitors', () => {
  it('Already registered? Sign in is an explicit sign-in returning to "/" and a link leads back to the start page', async () => {
    const value = authValue(null);
    render(
      <WithAuth value={value}>
        <ThemeProvider><MemoryRouter future={routerFuture}>
          <Register />
        </MemoryRouter></ThemeProvider>
      </WithAuth>,
    );
    await userEvent.setup().click(screen.getByRole('button', { name: 'Sign in' }));
    expect(value.signIn).toHaveBeenCalledWith('/');
    expect(value.login).not.toHaveBeenCalled();
    expect(screen.getByRole('link', { name: 'Back to the start page' })).toHaveAttribute('href', '/');
  });
});
