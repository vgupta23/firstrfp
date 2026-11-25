import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { authValue, WithAuth } from '../auth/testUtils';
import { routerFuture } from '../routerFuture';
import * as rfisApi from '../api/rfis';
import type { Rfi } from '../api/rfis';
import { RfiList } from './RfiList';

vi.mock('../api/rfis', async (orig) => {
  const real = await orig<typeof import('../api/rfis')>();
  return { ...real, listRfis: vi.fn(), createRfi: vi.fn() };
});

const mk = (id: string, status: Rfi['status'], title: string): Rfi => ({
  id,
  rfiNumber: `RFI-${id}`,
  title,
  description: null,
  status,
  createdBy: 'u',
  surveyJson: null,
  createdAt: '2026-01-01T00:00:00Z',
  closeAt: null,
  lastReturnComment: null,
});

function setup(roles: string[]) {
  vi.mocked(rfisApi.listRfis).mockImplementation((scope) =>
    Promise.resolve(scope === 'active' ? [mk('1', 'DRAFT', 'Active one')] : [mk('2', 'CLOSED', 'Old one')]),
  );
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <WithAuth value={authValue(roles)}>
      <QueryClientProvider client={qc}>
        <MemoryRouter future={routerFuture} initialEntries={['/rfis']}>
          <Routes>
            <Route path="/rfis" element={<RfiList />} />
            <Route path="/rfis/:id" element={<p>builder page</p>} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    </WithAuth>,
  );
}

beforeEach(() => vi.clearAllMocks());

describe('RfiList', () => {
  it('tabs request the right scope and show status badges', async () => {
    const user = userEvent.setup();
    setup(['legal_role']);
    expect(await screen.findByText('Active one')).toBeInTheDocument();
    expect(rfisApi.listRfis).toHaveBeenCalledWith('active');
    expect(screen.getByText('Draft')).toBeInTheDocument();

    await user.click(screen.getByRole('tab', { name: 'History' }));
    expect(await screen.findByText('Old one')).toBeInTheDocument();
    expect(rfisApi.listRfis).toHaveBeenCalledWith('history');
    expect(screen.getByText('Closed')).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: 'History' })).toHaveAttribute('aria-selected', 'true');
  });

  it.each([
    [['sme_role'], true],
    [['legal_role'], false],
    [['admin_role'], false],
  ])('New RFI button for %j is %s', async (roles, visible) => {
    setup(roles);
    await screen.findByText('Active one');
    expect(!!screen.queryByRole('button', { name: 'New RFI' })).toBe(visible);
  });

  it('creates an RFI with closeAt as ISO UTC and opens the builder', async () => {
    const user = userEvent.setup();
    vi.mocked(rfisApi.createRfi).mockResolvedValue(mk('9', 'DRAFT', 'T'));
    setup(['sme_role']);
    await user.click(await screen.findByRole('button', { name: 'New RFI' }));
    await user.type(screen.getByLabelText('Title'), 'Hosting');
    await user.type(screen.getByLabelText('Description'), 'About');
    await user.type(screen.getByLabelText(/close date/i), '2026-12-31T17:30');
    await user.click(screen.getByRole('button', { name: 'Create' }));
    await waitFor(() => expect(rfisApi.createRfi).toHaveBeenCalled());
    expect(vi.mocked(rfisApi.createRfi).mock.calls[0]![0]).toEqual({
      title: 'Hosting',
      description: 'About',
      closeAt: new Date('2026-12-31T17:30').toISOString(),
    });
    expect(await screen.findByText('builder page')).toBeInTheDocument();
  });

  it('shows an API error from create', async () => {
    const user = userEvent.setup();
    vi.mocked(rfisApi.createRfi).mockRejectedValue(new Error('title too long'));
    setup(['sme_role']);
    await user.click(await screen.findByRole('button', { name: 'New RFI' }));
    await user.type(screen.getByLabelText('Title'), 'x');
    await user.click(screen.getByRole('button', { name: 'Create' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('title too long');
  });
});
