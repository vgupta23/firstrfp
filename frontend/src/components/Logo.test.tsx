import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { Logo } from './Logo';

describe('Logo', () => {
  it('has the accessible name FirstRFP', () => {
    render(<Logo />);
    expect(screen.getByRole('img', { name: 'FirstRFP' })).toBeInTheDocument();
  });
  it('shows the wordmark and tagline only on request', () => {
    const { rerender } = render(<Logo />);
    expect(screen.queryByText('Where buyers and suppliers meet')).not.toBeInTheDocument();
    rerender(<Logo showWordmark />);
    expect(screen.getByText('Where buyers and suppliers meet')).toBeInTheDocument();
    expect(screen.getByText('RFP')).toBeInTheDocument();
  });
  it('honours size', () => {
    render(<Logo size={64} />);
    expect(screen.getByRole('img', { name: 'FirstRFP' })).toHaveAttribute('width', '64');
  });
});
