const env = import.meta.env;

export const config = {
  keycloakUrl: (env.VITE_KEYCLOAK_URL as string | undefined) || 'http://localhost:8180',
  realm: (env.VITE_KEYCLOAK_REALM as string | undefined) || 'rfi',
  clientId: (env.VITE_KEYCLOAK_CLIENT_ID as string | undefined) || 'rfi-portal-spa',
  apiUrl: (env.VITE_API_URL as string | undefined) || '',
};
