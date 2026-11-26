import html from '../../index.html?raw';
import { render, screen, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { describe, expect, it } from 'vitest';
import { WithAuth, authValue } from '../auth/testUtils';
import { ThemeProvider } from '../theme/ThemeProvider';
import { Home } from '../pages/Home';
import { Register } from '../pages/Register';
import { Layout } from './Layout';

const qc = () => new QueryClient({ defaultOptions: { queries: { retry: false } } });

describe('branding', () => {
  it('top bar has the logo and the theme toggle', () => {
    render(
      <ThemeProvider>
        <QueryClientProvider client={qc()}>
          <WithAuth value={authValue(['ROLE_ADMIN'])}>
            <MemoryRouter>
              <Routes>
                <Route element={<Layout />}>
                  <Route path="/" element={<p>x</p>} />
                </Route>
              </Routes>
            </MemoryRouter>
          </WithAuth>
        </QueryClientProvider>
      </ThemeProvider>,
    );
    const bar = screen.getByRole('banner');
    expect(within(bar).getByText('RFP')).toBeInTheDocument();
    expect(within(bar).getByText('Where buyers and suppliers meet')).toBeInTheDocument();
    expect(within(bar).getByRole('button', { name: 'Dark mode' })).toHaveAttribute('aria-pressed');
    expect(within(bar).getByRole('button', { name: 'Log out' })).toBeInTheDocument();
  });

  it('the shell shows exactly one brand while a loading/redirect screen is displayed', () => {
    render(
      <ThemeProvider>
        <QueryClientProvider client={qc()}>
          <WithAuth value={authValue(null, { loading: true })}>
            <MemoryRouter>
              <Routes>
                <Route element={<Layout />}>
                  <Route path="/" element={<Home />} />
                </Route>
              </Routes>
            </MemoryRouter>
          </WithAuth>
        </QueryClientProvider>
      </ThemeProvider>,
    );
    expect(screen.getByRole('status')).toHaveTextContent('Loading');
    expect(screen.getAllByText('RFP')).toHaveLength(1);
    expect(screen.queryByRole('img', { name: 'FirstRFP' })).not.toBeInTheDocument();
  });

  it('register page shows the brand and the toggle', () => {
    render(
      <ThemeProvider>
        <MemoryRouter>
          <Register />
        </MemoryRouter>
      </ThemeProvider>,
    );
    expect(screen.getByText('RFP')).toBeInTheDocument();
    expect(screen.getByText('Where buyers and suppliers meet')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Dark mode' })).toBeInTheDocument();
  });

  it('index.html is branded and loads theme-init.js before the bundle', () => {
    expect(html).toContain('<title>FirstRFP</title>');
    expect(html).toContain('href="/favicon.svg"');
    expect(html).toContain('name="color-scheme" content="light dark"');
    expect(html).toContain('name="theme-color"');
    expect(html.indexOf('name="theme-color"')).toBeLessThan(html.indexOf('/theme-init.js'));
    expect(html).toContain('name="description"');
    const init = html.indexOf('<script src="/theme-init.js"></script>');
    expect(init).toBeGreaterThan(-1);
    expect(init).toBeLessThan(html.indexOf('/src/main.tsx'));
    expect(html).not.toMatch(/<script(?![^>]*\bsrc=)[^>]*>/); // no inline scripts (CSP)
  });
});
