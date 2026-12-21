import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { Badge } from '../src/Badge.tsx';

describe('Badge', () => {
  it('renders its text and defaults to the neutral tone', () => {
    render(<Badge>Draft</Badge>);
    expect(screen.getByText('Draft').dataset.tone).toBe('neutral');
  });

  it('sets the tone and keeps extra classes', () => {
    render(
      <Badge tone="danger" className="x">
        Overdue
      </Badge>,
    );
    const el = screen.getByText('Overdue');
    expect(el.dataset.tone).toBe('danger');
    expect(el.className).toBe('ui-badge x');
  });
});
