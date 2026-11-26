# syntax=docker/dockerfile:1
# ---- build the SPA. VITE_* values are baked into the bundle at BUILD time.
FROM node:22.12-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci
COPY . .
ARG VITE_KEYCLOAK_URL=http://localhost:8180
ARG VITE_KEYCLOAK_REALM=rfi
ARG VITE_KEYCLOAK_CLIENT_ID=rfi-portal-spa
# empty = same origin: nginx proxies /api/ to the backend
ARG VITE_API_URL=
# empty = SurveyJS TRIAL mode (the Creator shows a trial banner); pass a permanent key as a build arg
ARG VITE_SURVEYJS_LICENSE_KEY=
ENV VITE_KEYCLOAK_URL=$VITE_KEYCLOAK_URL \
    VITE_KEYCLOAK_REALM=$VITE_KEYCLOAK_REALM \
    VITE_KEYCLOAK_CLIENT_ID=$VITE_KEYCLOAK_CLIENT_ID \
    VITE_API_URL=$VITE_API_URL \
    VITE_SURVEYJS_LICENSE_KEY=$VITE_SURVEYJS_LICENSE_KEY
RUN npm run build

# ---- serve: unprivileged nginx (uid 101) on 8080
FROM nginxinc/nginx-unprivileged:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY security-headers.inc /etc/nginx/conf.d/security-headers.inc
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=3s --start-period=5s --retries=5 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/ || exit 1
