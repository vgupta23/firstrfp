import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { isPendingStatus, StatusBadge } from './StatusBadge';
import type { RfiStatus } from '../api/rfis';

describe('StatusBadge', () => {
  it('marks only the pending state (Legal review) with the warm attention class', () => {
    const all: RfiStatus[] = ['DRAFT', 'LEGAL_REVIEW', 'APPROVED', 'PUBLISHED', 'CLOSED'];
    expect(all.filter(isPendingStatus)).toEqual(['LEGAL_REVIEW']);
    const { container } = render(<StatusBadge status="LEGAL_REVIEW" />);
    expect(container.firstElementChild).toHaveClass('badge', 'badge-legal_review', 'badge-pending');
  });
  it.each(['DRAFT', 'APPROVED', 'PUBLISHED', 'CLOSED'] as const)('%s keeps its own colour class (no orange)', (s) => {
    render(<StatusBadge status={s} />);
    const el = screen.getByText(/./);
    expect(el).toHaveClass(`badge-${s.toLowerCase()}`);
    expect(el).not.toHaveClass('badge-pending');
  });
});
