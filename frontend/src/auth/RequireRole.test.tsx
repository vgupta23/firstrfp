import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { routerFuture } from '../routerFuture';
import { RequireRole } from './RequireRole';
import { authValue, WithAuth } from './testUtils';

function renderGuard(value: ReturnType<typeof authValue>) {
  return render(
    <WithAuth value={value}>
      <MemoryRouter future={routerFuture}>
        <RequireRole roles={['sme_role', 'legal_role']}>
          <p>secret</p>
        </RequireRole>
      </MemoryRouter>
    </WithAuth>,
  );
}

describe('RequireRole', () => {
  it('RequireRole_rendersChildren_whenRoleMatches', () => {
    renderGuard(authValue(['vendor_role', 'legal_role']));
    expect(screen.getByText('secret')).toBeInTheDocument();
  });

  it('RequireRole_showsNotAllowed_whenRoleMissing', () => {
    renderGuard(authValue(['vendor_role']));
    expect(screen.queryByText('secret')).not.toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(/not allowed/i);
  });

  it('RequireRole_triggersLogin_whenUnauthenticated', () => {
    const value = authValue(null);
    renderGuard(value);
    expect(screen.queryByText('secret')).not.toBeInTheDocument();
    expect(value.login).toHaveBeenCalledTimes(1);
  });

  it('RequireRole_showsNothingAndDoesNotLogin_whileLoading', () => {
    const value = authValue(null, { loading: true });
    renderGuard(value);
    expect(value.login).not.toHaveBeenCalled();
    expect(screen.queryByText('secret')).not.toBeInTheDocument();
  });
});
