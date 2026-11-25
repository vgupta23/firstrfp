import { Model } from 'survey-core';

export function escapeHtml(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

/**
 * Builds a survey-core Model that never renders staff-authored HTML.
 * - onTextMarkdown: SurveyJS renders `options.html` as HTML, so titles, descriptions and
 *   choice texts are set to escaped plain text.
 * - onProcessHtml: covers html-type questions and completed/loading HTML. v1 decision: escape
 *   (shown as literal text) rather than strip or sanitize.
 * Use this for every Model created from JSON that staff authored.
 */
export function createSafeModel(json: object, opts: { mode?: 'edit' | 'display' } = {}): Model {
  const model = new Model(json);
  model.onTextMarkdown.add((_, options) => {
    options.html = escapeHtml(options.text);
  });
  model.onProcessHtml.add((_, options) => {
    options.html = escapeHtml(options.html);
  });
  model.mode = opts.mode ?? 'edit';
  return model;
}
