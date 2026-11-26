import { NavLink, Outlet } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { isActivelyQualified, useVendorProfile } from '../pages/vendor/common';
import { ADMIN, LEGAL, SME, VENDOR } from '../auth/roles';

export const VENDORS_STAFF = [LEGAL, ADMIN];

interface NavItem {
  to: string;
  label: string;
  roles: string[];
  end?: boolean;
}

const NAV: NavItem[] = [
  { to: '/rfis', label: 'RFIs', roles: [SME, LEGAL, ADMIN] },
  { to: '/vendors', label: 'Vendors', roles: VENDORS_STAFF },
  { to: '/bank', label: 'Question bank', roles: [SME, LEGAL, ADMIN] },
  { to: '/admin', label: 'Admin', roles: [ADMIN] },
];

/** Vendor nav: Active RFIs is always shown but is only a link once the vendor is QUALIFIED. */
function VendorNavItems() {
  const profile = useVendorProfile();
  const qualified = isActivelyQualified(profile.data);
  return (
    <>
      <li>
        <NavLink to="/vendor" end>
          Dashboard
        </NavLink>
      </li>
      <li>
        {qualified ? (
          <NavLink to="/vendor/rfis">Active RFIs</NavLink>
        ) : (
          <>
            <span
              className="nav-disabled"
              aria-disabled="true"
              aria-describedby="active-rfis-hint"
              title="Available once you are qualified"
            >
              Active RFIs
            </span>
            <span id="active-rfis-hint" className="visually-hidden">
              Available once you are qualified
            </span>
          </>
        )}
      </li>
      <li>
        <NavLink to="/vendor/profile">Vetting &amp; Profile</NavLink>
      </li>
    </>
  );
}

export function Layout() {
  const { user, logout } = useAuth();
  const items = NAV.filter((n) => user?.roles.some((r) => n.roles.includes(r)));
  const isVendor = !!user?.roles.includes(VENDOR);
  return (
    <div className="layout">
      <header className="topbar">
        <span className="app-name">RFI Portal</span>
        <span className="topbar-user">
          {user && <span>{user.email}</span>}
          {user && (
            <button type="button" onClick={logout}>
              Log out
            </button>
          )}
        </span>
      </header>
      <nav className="sidenav" aria-label="Main">
        <ul>
          {items.map((n) => (
            <li key={n.to}>
              <NavLink to={n.to} end={n.end}>
                {n.label}
              </NavLink>
            </li>
          ))}
          {isVendor && <VendorNavItems />}
        </ul>
      </nav>
      <main className="content">
        <Outlet />
      </main>
    </div>
  );
}
