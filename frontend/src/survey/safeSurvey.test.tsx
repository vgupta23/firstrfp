import { render } from '@testing-library/react';
import { Survey } from 'survey-react-ui';
import { describe, expect, it } from 'vitest';
import { createSafeModel } from './safeSurvey';

const EVIL = '<img src=x onerror=alert(1)>';

const json = {
  title: EVIL,
  description: EVIL,
  elements: [
    { type: 'text', name: 'q1', title: EVIL, description: `d ${EVIL}` },
    { type: 'radiogroup', name: 'q2', choices: [{ value: 'a', text: EVIL }] },
    { type: 'html', name: 'h1', html: `<b>x</b>${EVIL}<script>alert(2)</script>` },
  ],
};

describe('createSafeModel', () => {
  it('escapes HTML in titles, descriptions and choices as text', () => {
    const { container } = render(<Survey model={createSafeModel(json)} />);
    expect(container.querySelector('img')).toBeNull();
    expect(container.querySelector('script')).toBeNull();
    expect(container.textContent).toContain(EVIL); // visible as literal text
    expect(container.innerHTML).toContain('&lt;img');
  });

  it('escapes html-type questions', () => {
    const { container } = render(<Survey model={createSafeModel(json)} />);
    expect(container.querySelector('b')).toBeNull();
    expect(container.textContent).toContain('<b>x</b>');
  });

  it('escapes every special character', () => {
    const m = createSafeModel({ elements: [{ type: 'text', name: 'a', title: `&<>"'` }] });
    const { container } = render(<Survey model={m} />);
    expect(container.textContent).toContain(`&<>"'`); // shown literally
    expect(container.innerHTML).toContain('&amp;&lt;&gt;'); // not parsed as markup
  });

  it('defaults to edit mode and supports display mode', () => {
    expect(createSafeModel({}).mode).toBe('edit');
    expect(createSafeModel({}, { mode: 'display' }).mode).toBe('display');
  });
});
