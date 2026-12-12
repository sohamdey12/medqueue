# Production release candidate

The existing `compose.yaml` is local HTTP only. `compose.production.yaml` is a separate opt-in TLS configuration, not an override. It publishes only TCP 443; PostgreSQL, Spring Boot and the management port are private. Nginx verifies the backend certificate against a dedicated CA. Spring Boot remains in production mode and receives actual TLS connections, not trusted forwarded headers.

## Prerequisites (do not execute on the existing development stack)

- A dedicated host and domain, valid public certificate and key (`fullchain.pem`, `privkey.pem`), and a renewal process with controlled Nginx reload and backend restart after certificate changes.
- A separate backend PKCS12 keystore (`backend.p12`) containing its certificate, key and chain, with a certificate valid for DNS name `backend`. A corresponding trust CA (`ca.pem`) in a separate directory mounted into Nginx. The backend UID 10001 must be able to read its keystore. Keep keys outside Git and restrict filesystem permissions.
- A new, explicitly provisioned PostgreSQL volume dedicated to this deployment, never a development or verification volume. Establish encrypted backups and a tested restore procedure before using valuable data.
- Copy `.env.production.example` to `.env.production` and fill in the absolute certificate directory paths, distinct strong passwords, keystore password, dedicated volume and exact HTTPS origin without trailing slash. Environment files are sensitive; restrict permissions and do not print expanded Compose configuration.

After owner approval, provision the new volume and validate configuration with `docker compose --env-file .env.production -f compose.production.yaml config --quiet`. Use the same flags for all subsequent commands. Only then start with `up --build -d`. This configuration is not automatically started by the verification package. Do not point it at an existing development volume. Bootstrap through the documented interactive administrator profile with a new synthetic email and password. Never expose a database or management port.

## Release gates

Before public use, validate certificate hostname and chain on both TLS legs, HTTP rejection, secure session cookies, CSRF and origin rejection, unauthorized cross-tenant access, authenticated no-store behavior, readiness, V1–V11, backup restoration on a disposable copy, dependency and container vulnerability scans, and actual queue workflows. Measure mobile responsiveness, keyboard/focus behavior, contrast, reduced motion, bundle size and field performance. Confirm resource limits, secret rotation, log retention, monitoring and incident recovery. No compliance claim is made. This remains a synthetic-data portfolio demo until all applicable privacy, clinical and operational requirements are independently satisfied.

The production proxy compresses CSS/JavaScript and caches fingerprinted assets; it does not cache or compress authenticated API responses. HTML is revalidated. No measured performance improvement is claimed until benchmarked.
