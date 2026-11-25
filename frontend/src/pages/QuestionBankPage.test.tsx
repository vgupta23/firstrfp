import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../api/client';
import * as rfisApi from '../api/rfis';
import type { BankQuestion } from '../api/rfis';
import * as staff from '../api/staff';
import { authValue, WithAuth } from '../auth/testUtils';
import { routerFuture } from '../routerFuture';
import { QuestionBankPage } from './QuestionBankPage';

vi.mock('../api/rfis', async (orig) => ({ ...(await orig<typeof import('../api/rfis')>()), listBank: vi.fn() }));
vi.mock('../api/staff', async (orig) => ({
  ...(await orig<typeof import('../api/staff')>()),
  createBankItem: vi.fn(),
  updateBankItem: vi.fn(),
  deactivateBankItem: vi.fn(),
}));

const EVIL = '<img src=x onerror=alert(1)>';
const item: BankQuestion = {
  id: 'b1',
  category: 'Security',
  tags: ['iso'],
  questionJson: JSON.stringify({ type: 'text', name: 'q1', title: EVIL }),
  active: true,
  createdBy: 'u',
};

function wrap(roles: string[]) {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <WithAuth value={authValue(roles)}>
      <QueryClientProvider client={qc}>
        <MemoryRouter future={routerFuture}>
          <QuestionBankPage />
        </MemoryRouter>
      </QueryClientProvider>
    </WithAuth>,
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  vi.mocked(rfisApi.listBank).mockResolvedValue([item]);
});
afterEach(() => vi.restoreAllMocks());

describe('QuestionBankPage', () => {
  it('lists questions as text with category and tags, and searches', async () => {
    const { container } = wrap(['legal_role']);
    expect(await screen.findByText(EVIL)).toBeInTheDocument();
    expect(container.querySelector('img')).toBeNull();
    expect(screen.getByText('Security')).toBeInTheDocument();
    expect(screen.getByText('iso')).toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('Search'), 'cloud');
    await waitFor(() => expect(rfisApi.listBank).toHaveBeenCalledWith('', 'cloud'));
  });

  it('SME can add but not edit or deactivate', async () => {
    wrap(['sme_role']);
    await screen.findByText(EVIL);
    expect(screen.getByRole('button', { name: 'Add question' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Edit/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Deactivate/ })).not.toBeInTheDocument();
  });

  it('validates JSON client-side before adding', async () => {
    wrap(['sme_role']);
    await screen.findByText(EVIL);
    await userEvent.click(screen.getByRole('button', { name: 'Add question' }));
    const box = screen.getByLabelText('Question JSON');
    await userEvent.clear(box);
    await userEvent.type(box, 'not json');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/valid JSON/i);
    await userEvent.clear(box);
    await userEvent.click(box);
    await userEvent.paste('{"type":"text"}');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/name and type/i);
    expect(staff.createBankItem).not.toHaveBeenCalled();
  });

  it('rejects question JSON over 64 KB client-side', async () => {
    wrap(['sme_role']);
    await screen.findByText(EVIL);
    await userEvent.click(screen.getByRole('button', { name: 'Add question' }));
    const box = screen.getByLabelText('Question JSON');
    await userEvent.clear(box);
    await userEvent.click(box);
    await userEvent.paste(JSON.stringify({ type: 'text', name: 'n', title: 'x'.repeat(70_000) }));
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/64 KB/);
    expect(staff.createBankItem).not.toHaveBeenCalled();
  });

  it('adds a question with category and tags', async () => {
    vi.mocked(staff.createBankItem).mockResolvedValue(item);
    wrap(['sme_role']);
    await screen.findByText(EVIL);
    await userEvent.click(screen.getByRole('button', { name: 'Add question' }));
    await userEvent.type(screen.getByLabelText('Edit category'), 'Legal');
    await userEvent.type(screen.getByLabelText('Tags (comma separated)'), 'a, b');
    const box = screen.getByLabelText('Question JSON');
    await userEvent.clear(box);
    await userEvent.click(box);
    await userEvent.paste('{"type":"text","name":"n1","title":"T"}');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() =>
      expect(staff.createBankItem).toHaveBeenCalledWith({
        category: 'Legal',
        tags: ['a', 'b'],
        questionJson: '{"type":"text","name":"n1","title":"T"}',
      }),
    );
  });

  it('legal can edit and deactivate (with confirmation); curated error shown', async () => {
    vi.mocked(staff.updateBankItem).mockRejectedValue(new ApiError(400, 'question JSON needs name', true));
    vi.mocked(staff.deactivateBankItem).mockResolvedValue(undefined);
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    wrap(['legal_role']);
    await screen.findByText(EVIL);
    await userEvent.click(screen.getByRole('button', { name: /^Edit/ }));
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('question JSON needs name');
    expect(staff.updateBankItem).toHaveBeenCalledWith('b1', expect.objectContaining({ category: 'Security', tags: ['iso'] }));
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    const row = screen.getByText(EVIL).closest('li') as HTMLElement;
    await userEvent.click(within(row).getByRole('button', { name: /^Deactivate/ }));
    await waitFor(() => expect(staff.deactivateBankItem).toHaveBeenCalledWith('b1'));
  });
});
