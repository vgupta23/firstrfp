import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { RetryableLazy } from './RetryableLazy';

const Ok = ({ text }: { text: string }) => <p>{text}</p>;

describe('RetryableLazy', () => {
  afterEach(() => vi.restoreAllMocks());

  it('shows an alert when the chunk fails, and Retry re-attempts the import', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {});
    const user = userEvent.setup();
    let healthy = false;
    const load = vi.fn(() => (healthy ? Promise.resolve({ default: Ok }) : Promise.reject(new Error('chunk 404'))));
    render(<RetryableLazy load={load} label="The form designer" componentProps={{ text: 'designer ready' }} />);

    expect(await screen.findByRole('alert')).toHaveTextContent('The form designer could not be loaded');
    expect(load).toHaveBeenCalledTimes(2); // one automatic retry
    expect(screen.getByRole('button', { name: 'Reload page' })).toBeInTheDocument();

    healthy = true;
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('designer ready')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('recovers silently when the automatic retry succeeds', async () => {
    const load = vi
      .fn()
      .mockRejectedValueOnce(new Error('flaky'))
      .mockResolvedValue({ default: Ok });
    render(<RetryableLazy load={load} label="X" componentProps={{ text: 'fine' }} />);
    expect(await screen.findByText('fine')).toBeInTheDocument();
  });
});
