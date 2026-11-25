import type { ReactNode } from 'react';
import { Navigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { getVendorProfile, vendorKeys, type VendorStatus } from '../../api/vendor';
import { ErrorAlert } from '../../components/ErrorAlert';

/** Shared cache entry for the vendor's own profile (status drives nav, guards and the dashboard). */
export function useVendorProfile() {
  return useQuery({ queryKey: vendorKeys.profile, queryFn: getVendorProfile });
}

export const STATUS_LABELS: Record<VendorStatus, string> = {
  REGISTERED: 'Registered',
  DOCS_SUBMITTED: 'Documents submitted',
  QUALIFIED: 'Qualified',
  REJECTED: 'Rejected',
  EXPIRED: 'Expired',
};

/** Active-RFI routes: anyone not QUALIFIED goes to the Dashboard (never an error page). */
export function QualifiedOnly({ children }: { children: ReactNode }) {
  const profile = useVendorProfile();
  if (profile.isPending) return <p role="status">Loading…</p>;
  if (profile.error) return <ErrorAlert error={profile.error} />;
  if (profile.data.status !== 'QUALIFIED') return <Navigate to="/vendor" replace />;
  return <>{children}</>;
}
