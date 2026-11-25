import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as rfisApi from '../api/rfis';
import type { BankQuestion } from '../api/rfis';
import { QuestionBankPicker } from './QuestionBankPicker';

vi.mock('../api/rfis', async (orig) => {
  const real = await orig<typeof import('../api/rfis')>();
  return { ...real, listBank: vi.fn(), addBankQuestions: vi.fn() };
});

const item = (id: string, category: string, name: string): BankQuestion => ({
  id,
  category,
  tags: [],
  active: true,
  createdBy: 'x',
  questionJson: JSON.stringify({ type: 'text', name, title: `Title of ${name}` }),
});
const SECURITY = [item('b1', 'security', 'sec1'), item('b2', 'security', 'sec2')];
const ALL = [...SECURITY, item('b3', 'finance', 'fin1')];

function setup(onAdded = vi.fn()) {
  vi.mocked(rfisApi.listBank).mockImplementation((category) =>
    Promise.resolve(category === 'security' ? SECURITY : ALL),
  );
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={qc}>
      <QuestionBankPicker rfiId="r1" onAdded={onAdded} />
    </QueryClientProvider>,
  );
  return onAdded;
}

beforeEach(() => vi.clearAllMocks());

describe('QuestionBankPicker', () => {
  it('Picker_filtersByCategory_andAddsSelected', async () => {
    const user = userEvent.setup();
    const added = rfisApi.addBankQuestions as ReturnType<typeof vi.fn>;
    added.mockResolvedValue({ id: 'r1' });
    const onAdded = setup();
    expect(await screen.findByText('Title of fin1')).toBeInTheDocument();

    await user.type(screen.getByLabelText('Category'), 'security');
    await waitFor(() => expect(screen.queryByText('Title of fin1')).not.toBeInTheDocument());
    expect(vi.mocked(rfisApi.listBank)).toHaveBeenLastCalledWith('security', '');
    expect(screen.getByText('Title of sec2')).toBeInTheDocument();

    expect(screen.getByRole('button', { name: /add selected/i })).toBeDisabled();
    await user.click(screen.getByLabelText(/Title of sec1/));
    await user.click(screen.getByLabelText(/Title of sec2/));
    await user.click(screen.getByRole('button', { name: /add selected \(2\)/i }));

    await waitFor(() => expect(added).toHaveBeenCalledWith('r1', ['b1', 'b2']));
    await waitFor(() => expect(onAdded).toHaveBeenCalledTimes(1));
  });

  it('passes the search text', async () => {
    const user = userEvent.setup();
    setup();
    await screen.findByText('Title of fin1');
    await user.type(screen.getByLabelText('Search'), 'enc');
    await waitFor(() => expect(vi.mocked(rfisApi.listBank)).toHaveBeenLastCalledWith('', 'enc'));
  });

  it('shows API errors', async () => {
    const user = userEvent.setup();
    (rfisApi.addBankQuestions as ReturnType<typeof vi.fn>).mockRejectedValue(new Error('Duplicate question name: sec1'));
    setup();
    await user.click(await screen.findByLabelText(/Title of sec1/));
    await user.click(screen.getByRole('button', { name: /add selected/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Duplicate question name: sec1');
  });
});
