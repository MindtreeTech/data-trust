# syntax=docker/dockerfile:1
# ---- build ---------------------------------------------------------------
FROM node:24-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npx ng build --configuration production

# ---- serve ---------------------------------------------------------------
FROM nginx:1.31-alpine
# Pick up Alpine security fixes released after the base image was built; CA bundle for HTTPS upstreams (APIM).
RUN apk upgrade --no-cache && apk add --no-cache ca-certificates
# Runtime settings (CONTRACT.md section 9). BACKEND_URL: http://backend:8080 locally,
# the API Management gateway (https://apim-....azure-api.net) in Azure. Scheme + host[:port], no path.
ENV AUTH_MODE=dev \
    ENTRA_CLIENT_ID= \
    ENTRA_TENANT_ID= \
    API_SCOPE= \
    API_BASE=/api \
    BACKEND_URL=http://backend:8080
# 15-datatrust.envsh is sourced by the official entrypoint before templates are rendered:
# it writes assets/config.json and derives BACKEND_HOST / BACKEND_SNI / NGINX_RESOLVER.
COPY docker/15-datatrust.envsh /docker-entrypoint.d/15-datatrust.envsh
COPY docker/default.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /app/dist/web/browser /usr/share/nginx/html
RUN chmod +x /docker-entrypoint.d/15-datatrust.envsh
EXPOSE 80
HEALTHCHECK --interval=30s --timeout=3s CMD wget -qO- http://127.0.0.1/healthz || exit 1
