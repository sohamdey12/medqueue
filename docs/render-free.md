# Render Free portfolio deployment

Review the incremental patch against c1bb46b before approving a commit, push or deployment. Disable automatic deploys in the existing Render service before pushing anything. First application startup runs Flyway and can change neondb. Obtain owner approval for that release and confirm a recovery point before startup.

## Service settings

Use the existing private sohamdey12/medqueue repository, Docker runtime, Singapore region, one Free instance, repository root context, ./Dockerfile and /status as the health check. Leave the Docker command empty. Use the existing Singapore Neon Free project and confirm PostgreSQL 18.7 in its dashboard. Do not add a card, disk, paid compute, external OTP account or uptime pinger. Stop if a provider requests billing details. Review free allowances in both dashboards. Free Render services sleep after inactivity and lose in-memory login sessions on restart. [Render Free](https://render.com/docs/free) · [Port and TLS behavior](https://render.com/docs/web-services)

Provide only the following custom environment variables through the service's secret settings. Use the Render-provided PORT and RENDER_EXTERNAL_HOSTNAME. This candidate uses the assigned onrender.com origin.

| Variable | Value |
| --- | --- |
| NEON_HOST | Direct endpoint hostname copied from the existing Singapore Neon project's connection dialog. Omit user, password, scheme, port and query. |
| APP_DB_PASSWORD | Existing medqueue_app password |
| MIGRATION_DB_PASSWORD | Distinct medqueue_migrator password |

The launcher constructs the JDBC URL for neondb and schema medqueue. Both connections verify the endpoint name and certificate chain against the system CA bundle. Flyway uses the schema owner and the four-connection application pool uses medqueue_app. No project-owner credential is needed. [Neon connection security](https://neon.com/docs/connect/connect-securely)

Render terminates public HTTPS. Only Nginx listens on the assigned public port. Nginx discards forwarded identity and scheme headers and verifies the loopback Spring TLS certificate generated at startup. This keeps Spring's existing HTTPS check and secure session policy intact. Management listens on loopback. Nginx exposes readiness alone. One worker, a 192 MiB Java heap and bounded Tomcat threads reserve memory for native allocations. Both processes share the instance lifecycle.

## One-time administration and demonstration

After an approved migration, run the same reviewed image interactively from a trusted workstation. Supply runtime variables from a private shell or password manager. Use an operator-owned synthetic email and a fresh password. The existing bootstrap command reads its password through the terminal with echo disabled, enforces first-admin rules and audits creation. It disables Flyway for this invocation. Never paste the admin password into Docker arguments or Render settings.

~~~sh
docker run -it -e PORT=10000 -e RENDER_EXTERNAL_HOSTNAME -e NEON_HOST -e APP_DB_PASSWORD -e MIGRATION_DB_PASSWORD -e MEDQUEUE_BOOTSTRAP_EMAIL medqueue-render-review:verified bootstrap-admin
~~~

For an approved synthetic directory demo, sign in as the administrator, create **Meridian Demo Hospital** with location **Demo District, Singapore** and zone **Asia/Singapore**, then grant a hospital administrator account **manager@meridian.example**. Use that account to create **Demo General Medicine**, assign **Dr Avery Sample** with **doctor@meridian.example** and publish a future 09:00–10:00 session with 15-minute slots. Set unique private passwords through the staff provisioning UI. Look up the hospital and doctor in the public directory. Check for the same names before repeating setup. The release does not seed on startup. Public registration and recovery require OTP delivery. The launcher clears provider credentials and fixture settings, so the hosted demonstration uses the directory and provisioned staff workflows. Exercise patient registration only in the isolated browser suite.

## Local acceptance

Run from the repository root with Docker Desktop in Linux mode, Python 3 and Node 24. The smoke runner creates uniquely named local resources and synthetic secrets, starts PostgreSQL 18.7 on an internal network, supplies a temporary test CA to the newly created app container and publishes the gateway on a random loopback port. It stops its containers and retains all Docker resources. Each run consumes additional local disk space.

~~~sh
docker build -f Dockerfile -t medqueue-render-review:verified .
python infrastructure/render-verify.py
node --test e2e/scripts/isolation.test.mjs e2e/scripts/safe-reporter.test.mjs
(cd frontend && npm ci && npm test && npm run build)
~~~

For the full 85 backend and 14 browser cases see the [regression record](../PROJECT_STATUS.md) and [isolated browser procedure](checkpoint4d-verification.md). Run lifecycle suites that automatically remove temporary Docker resources only with owner approval. Never aim a write-capable suite at Neon. After release approval check the assigned HTTPS origin, /status, a deep link, the directory, secure login and cross-hospital denial. If readiness fails, stop the rollout and inspect sanitized startup diagnostics. Use a previously verified application image only when schema-compatible. Do not undo Flyway history.
