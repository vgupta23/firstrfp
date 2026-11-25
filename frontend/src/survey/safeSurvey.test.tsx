import { render } from '@testing-library/react';
import { Survey } from 'survey-react-ui';
import { describe, expect, it } from 'vitest';
import { createSafeModel } from './safeSurvey';

const ANSWER = '<i>V</i>&';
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

  it('shows markup-like input as literal text, not elements', () => {
    const input = '<b>x</b>&<i>y</i>';
    const m = createSafeModel({ elements: [{ type: 'text', name: 'a', title: input }] });
    const { container } = render(<Survey model={m} />);
    expect(container.querySelector('b')).toBeNull();
    expect(container.querySelector('i')).toBeNull();
    expect(container.querySelector('.sd-question__title')?.textContent).toContain(input);
  });

  it('does not inject an answer substituted into an html question {placeholder}', () => {
    const m = createSafeModel({
      elements: [
        { type: 'text', name: 'q1' },
        { type: 'html', name: 'h', html: 'You said: {q1}' },
      ],
    });
    m.setValue('q1', ANSWER);
    const { container } = render(<Survey model={m} />);
    expect(container.querySelector('i')).toBeNull();
    expect(container.textContent).toContain('You said: <i>V</i>&'); // answer shown as literal text
  });

  it('strips completedHtml and substitutes nothing on the completed page', () => {
    const m = createSafeModel({
      completedHtml: `<img src=x onerror=alert(1)>{q1}`,
      completedBeforeHtml: `<img src=x onerror=alert(3)>{q1}`,
      loadingHtml: `<img src=x onerror=alert(4)>{q1}`,
      completedHtmlOnCondition: [{ expression: '{q1} notempty', html: `<img src=x onerror=alert(5)>{q1}` }],
      elements: [{ type: 'text', name: 'q1' }],
    });
    m.setValue('q1', ANSWER);
    m.doComplete();
    const { container } = render(<Survey model={m} />);
    expect(m.processedCompletedHtml).not.toContain('<');
    expect(m.processedLoadingHtml).not.toContain('<');
    expect(m.processedCompletedBeforeHtml).not.toContain('<');
    expect(container.querySelector('img')).toBeNull();
    expect(container.querySelector('i')).toBeNull();
    expect(container.innerHTML).not.toContain('onerror');
  });

  it('strips survey-level html properties from the JSON, including localized variants', () => {
    const m = createSafeModel({
      completedHtml: { default: '<b>x</b>', de: '<b>y</b>' },
      'completedHtml-fr': '<b>z</b>',
      loadingHtml: '<b>l</b>',
      elements: [{ type: 'text', name: 'q1' }],
    });
    expect(m.completedHtml).toBe('');
    expect(m.loadingHtml).toBe('');
    expect(m.completedBeforeHtml).toBe('');
    expect(m.completedHtmlOnCondition).toHaveLength(0);
  });

  it('defaults to edit mode and supports display mode', () => {
    expect(createSafeModel({}).mode).toBe('edit');
    expect(createSafeModel({}, { mode: 'display' }).mode).toBe('display');
  });
});
