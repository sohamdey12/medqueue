# Phase 2 checkpoint 1 verification

This is the accepted checkpoint 1 procedure at its recorded baseline. Do not rerun creation on the already-provisioned review volume. For checkpoint 2 use [browser-auth.md](browser-auth.md); that checkpoint adds V3 and a second integration suite.

Run each block in the same PowerShell window from the MedQueue repository. Stop at the first failed check. Use synthetic identities and a newly generated password held in a password manager. Share only test totals, HTTP statuses and the bootstrap outcome. Keep passwords, database URLs with credentials, password hashes and expanded Compose configuration private.

## 1. Build and exercise the use case

```powershell
Set-Location -LiteralPath 'C:\Users\deyso\Desktop\Projects\project'
.\backend\mvnw.cmd --batch-mode '-Dtest=*Test,BootstrapAdministratorIT' verify
if ($LASTEXITCODE -ne 0) { throw 'Checkpoint tests or packaging failed. Stop here.' }
```

The Maven wrapper uses the Boot-managed crypto, Jupiter and PostgreSQL Testcontainers dependencies. Expect ten tests (six unit and four PostgreSQL integration tests), zero failures/errors/skips, and BUILD SUCCESS. The integration test starts its own PostgreSQL 18.7 container and exercises V1 followed by V2, concurrent first-admin creation, retry, account collision, audit rollback, runtime privileges and two-hospital membership constraints. The unit tests cover credential validation, terminal array handling, password matching and UTC. The additional integration case uses the reported email and a CharBuffer-backed password with surrounding spaces. Docker Desktop must be running in Linux-container mode. Registry, Docker pipe, or container startup errors prevent verification. The Dockerfile's ordinary Maven build runs the unit tests. CI explicitly selects the Docker-dependent integration test on the runner.

## 2. First-time review stack setup

For the existing running review stack, skip this block and continue to section 3. For first-time setup, run this block after the tests pass. It gives the review stack its own network, images, volume and localhost port. It reads the existing database variables from the private .env file. Conventional Compose project names are used for generated images and volumes. Reserve port 18080 for this check.

```powershell
$reviewOverride = Join-Path $env:TEMP ('medqueue-review-' + [guid]::NewGuid() + '.yaml')
@'
services:
  web:
    ports: !override
      - "127.0.0.1:18080:80"
'@ | Set-Content -LiteralPath $reviewOverride -Encoding ascii
$review = @('-p', 'medqueue-identity-review', '-f', 'compose.yaml', '-f', $reviewOverride)
docker compose @review up --build --wait --wait-timeout 240
if ($LASTEXITCODE -ne 0) { throw 'Review stack startup failed.' }
docker compose @review exec -T db psql -X -v ON_ERROR_STOP=1 -U postgres -d medqueue -Atc "SELECT version,success FROM medqueue.flyway_schema_history ORDER BY installed_rank; SELECT count(*) FROM medqueue.account WHERE kind='SUPER_ADMIN';"
if ($LASTEXITCODE -ne 0) { throw 'Migration inspection failed.' }
(Invoke-WebRequest -UseBasicParsing http://127.0.0.1:18080/).StatusCode
(Invoke-RestMethod http://127.0.0.1:18080/status).status
curl.exe -s -o NUL -w '%{http_code}' http://127.0.0.1:18080/actuator/health
```

Expect 1|t and 2|t. The administrator count on a fresh review volume is 0. A previously bootstrapped review volume retains its administrator. Expect homepage 200, readiness UP and public management path 404. Open http://127.0.0.1:18080 and select **Check connection**. Expect the application and database readiness message. A port conflict or failed health check requires investigation before bootstrap.

## 3. Verify the revised package against the existing review database

The owner observed two failed attempts with zero administrator accounts and zero bootstrap events. Both reached the old combined validation branch. The logs do not identify the failed field or establish a Windows or Compose input defect. A Windows Java 21 terminal probe accepted the same address and a disposable hidden marker through the old two-read sequence. The revised process takes the synthetic email from its environment and reads the password once through Java Console with echo disabled. A missing console, cancelled input, invalid email and out-of-bounds password each have distinct messages. Password length uses Java UTF-16 units, as before.

From the project root, after section 1 passes, run the following in one PowerShell window. Only the one-off backend image needs rebuilding. The port override in section 2 applies to the web service and is unnecessary for these commands.

```powershell
$review = @('-p', 'medqueue-identity-review', '-f', 'compose.yaml')
$db = docker compose @review ps -q --status running db
if ($LASTEXITCODE -ne 0 -or !$db) { throw 'Running review database required. Stop here.' }
$mountJson = docker inspect --format '{{json .Mounts}}' $db
if ($LASTEXITCODE -ne 0) { throw 'Could not inspect review database mounts.' }
$dataMount = ($mountJson | ConvertFrom-Json) | Where-Object Destination -eq '/var/lib/postgresql'
if ($dataMount.Name -ne 'medqueue-identity-review_pgdata') { throw 'Unexpected database volume. Stop here.' }

function Get-ReviewBootstrapCounts {
    $sql = "SELECT (SELECT count(*) FROM medqueue.account WHERE kind='SUPER_ADMIN'), (SELECT count(*) FROM medqueue.audit_event WHERE action='BOOTSTRAP_ADMIN'), (SELECT count(*) FROM medqueue.audit_event e JOIN medqueue.account a ON a.id=e.actor_id WHERE e.action='BOOTSTRAP_ADMIN' AND e.resource_id=a.id::text AND a.active AND a.kind='SUPER_ADMIN' AND a.email='admin@medqueue.example');"
    $counts = docker compose @review exec -T db psql -X -v ON_ERROR_STOP=1 -U postgres -d medqueue -Atc $sql
    if ($LASTEXITCODE -ne 0) { throw 'Read-only review query failed.' }
    return $counts
}
$before = Get-ReviewBootstrapCounts
"Before: $before"
if ($before -ne '0|0|0') { throw 'Review existing records before proceeding. Preserve the volume.' }
docker compose @review build backend
if ($LASTEXITCODE -ne 0) { throw 'Backend image build failed.' }
```

The three numbers count all platform administrators, all bootstrap audit events, and events linked to the expected active account. The project and volume guards prevent a write to the foundation database. Keep this window open for creation and retry.

```powershell
docker compose @review run --rm --no-deps -e MEDQUEUE_BOOTSTRAP_EMAIL=admin@medqueue.example -e SPRING_PROFILES_ACTIVE=bootstrap-admin backend
if ($LASTEXITCODE -ne 0) { throw 'Creation failed. Stop and share only the field-specific error.' }
$created = Get-ReviewBootstrapCounts
"After creation: $created"
if ($created -ne '1|1|1') { throw 'Unexpected creation counts. Stop here.' }
```

Wait for **New administrator password (hidden)**. Enter the private password at that prompt and press Enter once. Expect **Administrator created.** Use an interactive PowerShell terminal with attached stdin. Avoid pipes, redirection, transcripts, and `-T` on the bootstrap command. Use `-T` only for the read-only SQL command. Keep the password out of PowerShell commands, environment variables and .env. The one-off process is removed on exit. The review volume retains the account.

```powershell
docker compose @review run --rm --no-deps -e MEDQUEUE_BOOTSTRAP_EMAIL=admin@medqueue.example -e SPRING_PROFILES_ACTIVE=bootstrap-admin backend
if ($LASTEXITCODE -ne 0) { throw 'Retry failed. Stop here.' }
$retried = Get-ReviewBootstrapCounts
"After retry: $retried"
if ($retried -ne '1|1|1') { throw 'Unexpected retry counts. Stop here.' }
```

Expect **Administrator already provisioned.** This is an idempotent provisioning check. Login verification belongs to the next checkpoint. If either attempt fails, use `Get-ReviewBootstrapCounts` in the same window to report counts. Leave both Compose projects and volumes in place.

## Timezone policy

Maven Surefire starts forked test JVMs with `-Duser.timezone=UTC` even on hosts with a different local zone. This covers unit tests and the explicitly selected PostgreSQL IT. No machine-wide Java options are needed. The setting is test-only. At runtime the PostgreSQL bootstrap configures the database default as UTC and timestamps use timestamptz. The application JVM inherits its launch environment's timezone; JDBC clients can set their own session timezone. Business instants should use explicit offsets and hospital-local dates should use each hospital's IANA zone. Runtime verification must inspect the actual session when a specific timezone is required.
