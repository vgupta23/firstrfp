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
 * Survey-level properties that survey-core renders as raw HTML (survey-react-ui uses
 * dangerouslySetInnerHTML for them) and into which `{question}` answers are substituted
 * AFTER onProcessHtml runs. Verified against survey-core 3.2.7 (surveyjs_definition.json).
 */
const SURVEY_HTML_PROPS = ['completedHtml', 'completedBeforeHtml', 'loadingHtml', 'completedHtmlOnCondition'];

function stripSurveyHtml(json: object): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(json)) {
    // also drops locale-suffixed keys such as "completedHtml-fr"
    if (SURVEY_HTML_PROPS.some((p) => k === p || k.startsWith(`${p}-`))) continue;
    out[k] = v;
  }
  return out;
}

/**
 * Builds a survey-core Model for staff-authored JSON that never renders staff HTML or
 * injects answers into HTML. Covered paths:
 * 1. Survey-level HTML (completedHtml, completedBeforeHtml, loadingHtml,
 *    completedHtmlOnCondition, incl. locale variants) is removed from the JSON and cleared on
 *    the model. The app must render its own completion/loading message.
 * 2. onTextMarkdown: titles, descriptions, choice/row/column texts etc. are set to escaped text
 *    (SurveyJS renders `options.html` as HTML).
 * 3. onProcessHtml (html-type questions): the HTML is escaped (v1: shown as literal text). For
 *    html questions survey-core substitutes `{q}` placeholders before raising the event (verified
 *    by test), so substituted answers are escaped too.
 * Not covered: custom components/widgets that bypass these events. Use for every Model built from
 * staff-authored JSON.
 */
export function createSafeModel(json: object, opts: { mode?: 'edit' | 'display' } = {}): Model {
  const model = new Model(stripSurveyHtml(json));
  model.completedHtml = '';
  model.completedBeforeHtml = '';
  model.loadingHtml = '';
  model.completedHtmlOnCondition.splice(0);
  model.onTextMarkdown.add((_, options) => {
    options.html = escapeHtml(options.text);
  });
  model.onProcessHtml.add((_, options) => {
    options.html = escapeHtml(options.html);
  });
  model.mode = opts.mode ?? 'edit';
  return model;
}
