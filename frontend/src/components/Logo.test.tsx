import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { Logo } from './Logo';

describe('Logo', () => {
  it('mark-only has the accessible name FirstRFP', () => {
    render(<Logo />);
    expect(screen.getByRole('img', { name: 'FirstRFP' })).toBeInTheDocument();
  });
  it('with the wordmark the text names the brand and the svg is hidden (no double announcement)', () => {
    const { container } = render(<Logo showWordmark />);
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
    expect(container.querySelector('svg')).toHaveAttribute('aria-hidden', 'true');
    expect(screen.getByText('RFP')).toBeInTheDocument();
    expect(screen.getByText('Where buyers and suppliers meet')).toBeInTheDocument();
  });
  it('hides the wordmark and tagline by default', () => {
    render(<Logo />);
    expect(screen.queryByText('Where buyers and suppliers meet')).not.toBeInTheDocument();
  });
  it('honours size', () => {
    render(<Logo size={64} />);
    expect(screen.getByRole('img', { name: 'FirstRFP' })).toHaveAttribute('width', '64');
  });
});
