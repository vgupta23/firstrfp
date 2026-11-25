export interface SurveyQuestion {
  name: string;
  title: string;
}

/** Parses a stored survey/question JSON string into an object; returns {} when absent or invalid. */
export function parseObject(text: string | null | undefined): Record<string, unknown> {
  if (!text) return {};
  try {
    const v: unknown = JSON.parse(text);
    return v && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : {};
  } catch {
    return {};
  }
}

function plainTitle(t: unknown, fallback: string): string {
  if (typeof t === 'string' && t) return t;
  if (t && typeof t === 'object') {
    const d = (t as Record<string, unknown>).default;
    if (typeof d === 'string' && d) return d;
  }
  return fallback;
}

export function questionTitle(q: Record<string, unknown>): string {
  const name = typeof q.name === 'string' ? q.name : '(unnamed)';
  return plainTitle(q.title, name);
}

/** Flattens the questions (not panels) of a SurveyJS definition. */
export function collectQuestions(survey: Record<string, unknown>): SurveyQuestion[] {
  const out: SurveyQuestion[] = [];
  const walk = (list: unknown): void => {
    if (!Array.isArray(list)) return;
    for (const e of list) {
      if (!e || typeof e !== 'object') continue;
      const el = e as Record<string, unknown>;
      if (typeof el.type === 'string' && typeof el.name === 'string' && el.type !== 'panel') {
        out.push({ name: el.name, title: questionTitle(el) });
      }
      walk(el.elements);
      walk(el.templateElements);
    }
  };
  walk(survey.pages);
  walk(survey.elements);
  return out;
}
