import type { Model } from 'survey-core';
import { DefaultDark, DefaultLight } from 'survey-core/themes';
import { useLayoutEffect } from 'react';
import { useTheme, type Theme } from '../theme/ThemeProvider';

/**
 * Brand overrides on top of SurveyJS's built-in Default light/dark themes (survey-core 3.2.7 `cssVariables`), so forms
 * share the FirstRFP blue palette. Only --sjs2-* brand variables are overridden; everything else stays SurveyJS default.
 */
const BRAND: Record<Theme, Record<string, string>> = {
  light: {
    '--sjs2-color-project-brand-600': '#1d4ed8',
  },
  dark: {
    '--sjs2-color-project-brand-600': '#5b9bff',
  },
};

export function surveyThemeFor(theme: Theme) {
  const base = theme === 'dark' ? DefaultDark : DefaultLight;
  return { ...base, cssVariables: { ...base.cssVariables, ...BRAND[theme] } };
}

/** Re-applies the matching SurveyJS theme whenever the app theme changes. */
export function useSurveyTheme(model: Model): void {
  const { theme } = useTheme();
  // Layout effect: the theme lands before first paint, so a dark page never flashes a light survey.
  useLayoutEffect(() => {
    // The theme object types are looser than ITheme's optional fields; applyTheme only reads known keys.
    model.applyTheme(surveyThemeFor(theme) as Parameters<Model['applyTheme']>[0]);
  }, [model, theme]);
}
