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
import { QualifiedOnly } from './pages/vendor/common';
import { VendorHome } from './pages/vendor/VendorHome';
import { VendorProfile } from './pages/vendor/VendorProfile';
import { VendorResponseView } from './pages/vendor/VendorResponseView';
import { VendorRespond } from './pages/vendor/VendorRespond';
import { VendorRfiList } from './pages/vendor/VendorRfiList';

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
          <Route path="/vendor" element={guardedEl([VENDOR], <VendorHome />)} />
          <Route path="/vendor/rfis" element={guardedEl([VENDOR], <QualifiedOnly><VendorRfiList /></QualifiedOnly>)} />
          <Route path="/vendor/rfis/:id" element={guardedEl([VENDOR], <QualifiedOnly><VendorRespond /></QualifiedOnly>)} />
          <Route path="/vendor/responses/:rfiId" element={guardedEl([VENDOR], <VendorResponseView />)} />
          <Route path="/vendor/profile" element={guardedEl([VENDOR], <VendorProfile />)} />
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
