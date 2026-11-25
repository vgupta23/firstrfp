import type { ReactNode } from 'react';
import { Route, Routes } from 'react-router-dom';
import { AuthProvider } from './auth/AuthProvider';
import { RequireRole } from './auth/RequireRole';
import { ADMIN, LEGAL, STAFF, VENDOR } from './auth/roles';
import { Layout } from './layout/Layout';
import { Home } from './pages/Home';
import { RfiBuilder } from './pages/RfiBuilder';
import { RfiResponses } from './pages/RfiResponses';
import { RfiList } from './pages/RfiList';
import { Register } from './pages/Register';
import { Stub } from './pages/Stub';

const guardedEl = (roles: string[], el: ReactNode): ReactNode => <RequireRole roles={roles}>{el}</RequireRole>;
const guarded = (roles: string[], title: string): ReactNode => guardedEl(roles, <Stub title={title} />);

export function AppRoutes() {
  return (
      <Routes>
        <Route path="/register" element={<Register />} />
        <Route path="/auth/callback" element={<p role="status">Signing in…</p>} />
        <Route path="/auth/silent" element={null} />
        <Route element={<Layout />}>
          <Route path="/" element={<Home />} />
          <Route path="/rfis" element={guardedEl(STAFF, <RfiList />)} />
          <Route path="/rfis/:id" element={guardedEl(STAFF, <RfiBuilder />)} />
          <Route path="/rfis/:id/responses" element={guardedEl(STAFF, <RfiResponses />)} />
          <Route path="/vendors" element={guarded([LEGAL, ADMIN], 'Vendors')} />
          <Route path="/bank" element={guarded(STAFF, 'Question bank')} />
          <Route path="/admin" element={guarded([ADMIN], 'Admin')} />
          <Route path="/vendor" element={guarded([VENDOR], 'Vendor dashboard')} />
          <Route path="/vendor/rfis" element={guarded([VENDOR], 'My RFIs')} />
          <Route path="/vendor/rfis/:id" element={guarded([VENDOR], 'RFI response')} />
          <Route path="/vendor/profile" element={guarded([VENDOR], 'Vendor profile')} />
          <Route path="*" element={<p role="alert">Page not found.</p>} />
        </Route>
      </Routes>
  );
}

export function App() {
  return (
    <AuthProvider>
      <AppRoutes />
    </AuthProvider>
  );
}
