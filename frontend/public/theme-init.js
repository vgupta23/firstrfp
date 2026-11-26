// Runs synchronously from <head> (before CSS and the app bundle) so the first paint already has the right theme.
// External file because the CSP forbids inline scripts. Keep in sync with src/theme/ThemeProvider.tsx.
(function () {
  var theme = null;
  try {
    var stored = window.localStorage.getItem('firstrfp-theme');
    if (stored === 'light' || stored === 'dark') theme = stored;
  } catch (e) {
    /* storage unavailable: fall through to the OS preference */
  }
  if (!theme) {
    try {
      theme = window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
    } catch (e) {
      theme = 'light';
    }
  }
  document.documentElement.setAttribute('data-theme', theme);
  try {
    var meta = document.querySelector('meta[name="theme-color"]');
    if (meta) meta.setAttribute('content', theme === 'dark' ? '#0a1226' : '#1d4ed8');
  } catch (e) {
    /* cosmetic only */
  }
})();
