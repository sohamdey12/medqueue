# MedQueue Phase 1 verification on Windows 11

Use ordinary Windows PowerShell with Docker Desktop running in Linux-container mode. Run one block at a time. Stop on a failed check and share the command and its first error, with secrets removed. Keep the same PowerShell window and project folder through the checkpoints.

## 1. Locate the project

```powershell
Set-Location -LiteralPath 'C:\Users\deyso\Desktop\Projects\project' -ErrorAction Stop
Get-Location
'compose.yaml','backend\pom.xml','frontend\package.json','.env.example' | ForEach-Object {
    [pscustomobject]@{ File = $_; Present = Test-Path -LiteralPath $_ }
}
docker info --format '{{.OSType}} {{.ServerVersion}}'
docker compose version
```

Expect four True values and a linux Docker server. If the project folder is missing, download [MedQueue-Phase-1.zip](https://chatgpt.com/library?file_id=libfile_fa1b01475df08191a69f081d2c513074&account_id=personal). If saved in Downloads under its original name, run the following in PowerShell. This creates a fresh directory and preserves existing work.

```powershell
$projectCopy = Join-Path $env:USERPROFILE ('MedQueue-' + (Get-Date -Format yyyyMMdd-HHmmss))
Expand-Archive -LiteralPath "$env:USERPROFILE\Downloads\MedQueue-Phase-1.zip" -DestinationPath $projectCopy -ErrorAction Stop
Set-Location -LiteralPath $projectCopy
Get-Item compose.yaml, backend\pom.xml, frontend\package.json, .env.example
```

## 2. Configure once

On the first run generate three private passwords. If .env already exists, keep its values. Existing PostgreSQL volumes retain the credentials set on first initialization.

```powershell
if (!(Test-Path -LiteralPath .env)) {
    $keys = 'POSTGRES_PASSWORD','APP_DB_PASSWORD','MIGRATION_DB_PASSWORD'
    $keys | ForEach-Object { "$_=$([guid]::NewGuid().ToString('N'))" } | Set-Content -Encoding ascii .env
}
docker compose config --quiet
if ($LASTEXITCODE) { throw 'Check the named variable in .env locally.' }
docker compose config --services
```

Expect db, backend and web. If .env was copied from the blank example earlier, fill its empty values privately, then rerun the quiet check. Avoid sharing expanded Compose configuration because it contains credentials.

## 3. Resolve and verify the frontend lockfile

```powershell
Push-Location frontend
try {
    if (!(Test-Path package-lock.json)) {
        npm.cmd install --package-lock-only
        if ($LASTEXITCODE) { throw 'Lockfile generation failed.' }
    }
    $before = (Get-FileHash package-lock.json).Hash
    npm.cmd ci
    if ($LASTEXITCODE) { throw 'Clean locked install failed.' }
    if ((Get-FileHash package-lock.json).Hash -ne $before) { throw 'Lockfile changed.' }
    npm.cmd ls --depth=0
    if ($LASTEXITCODE) { throw 'Check dependency versions.' }
    npm.cmd run build
    if ($LASTEXITCODE -or !(Test-Path dist/index.html)) { throw 'Frontend build failed.' }
    npm.cmd audit
} finally { Pop-Location }
```

The build invokes TypeScript strict checking and then Vite. Expect a dist/index.html and generated assets. Review any advisories before signing off. ENOTFOUND means name resolution failed; ETARGET means npm reached a registry but it could not supply the requested release. Report the exact coordinate in that case. Preserve the generated lockfile. The current Dockerfile falls back to npm install when it is absent, so a successful image build alone cannot prove a locked install.

## 4. Verify Java

```powershell
.\backend\mvnw.cmd --batch-mode clean verify
if ($LASTEXITCODE -or !(Test-Path backend/target/medqueue-0.1.0.jar)) { throw 'Java build failed.' }
.\backend\mvnw.cmd --batch-mode dependency:tree
if ($LASTEXITCODE) { throw 'Dependency tree unresolved.' }
```

Expect BUILD SUCCESS and the executable JAR. No Java test classes ship in this foundation; packaging success is a build result. An unresolved parent POM or failed wrapper download needs the exact URL/error checked before proceeding.

## 5. Start the three services

```powershell
docker compose up --build --wait --wait-timeout 240
if ($LASTEXITCODE) { docker compose ps -a; throw 'Stack failed to become ready.' }
docker compose ps
docker compose images
```

Expect db and web healthy, backend running. A first image pull/build may take several minutes. For a failure inspect `docker compose logs --tail 80 backend` and the corresponding db or web log. A missing image tag is distinct from a DNS failure. If port 8080 is occupied, identify its owner with `Get-NetTCPConnection -LocalPort 8080 -State Listen`. Preserve database volumes when troubleshooting.

## 6. Verify database access and the actual Flyway run

```powershell
docker compose exec -T db psql -X -v ON_ERROR_STOP=1 -U postgres -d medqueue -c "SELECT version, description, success FROM medqueue.flyway_schema_history ORDER BY installed_rank"
'SELECT current_user, current_schema();' | docker compose exec -T db sh -c 'export PGPASSWORD=$APP_DB_PASSWORD; exec psql -X -h 127.0.0.1 -U medqueue_app -d medqueue -At'
docker compose exec -T db psql -X -U postgres -d medqueue -Atc "SELECT has_schema_privilege('medqueue_app','medqueue','USAGE'),has_schema_privilege('medqueue_app','medqueue','CREATE')"
```

Expect one successful V1 record (version 1, foundation, t), runtime connection medqueue_app|medqueue, and privileges t|f. The V1 row is the evidence Flyway executed through Spring.

## 7. Verify HTTP, the proxy and the browser

```powershell
docker compose exec -T web wget -qO- http://backend:8081/actuator/health
docker compose exec -T web wget -qO- http://backend:8081/actuator/health/liveness
docker compose exec -T web wget -qO- http://backend:8081/actuator/health/readiness
Invoke-RestMethod 'http://127.0.0.1:8080/status'
(Invoke-WebRequest -UseBasicParsing 'http://127.0.0.1:8080/').StatusCode
curl.exe -si -H "Accept: application/problem+json" http://127.0.0.1:8080/api/v1/missing
curl.exe -s -o NUL -w "%{http_code}" http://127.0.0.1:8080/actuator/health
Start-Process 'http://127.0.0.1:8080/'
```

Expect UP for all health checks, 200 for the page, HTTP 404 plus application/problem+json and a JSON status of 404 for the missing API route, and 404 for the public Actuator URL. In the browser confirm **System status** appears. Click **Check connection** and wait for **The application and database are ready.** This proves the React bundle runs and receives the database-backed result through Nginx. A successful HTML download alone only proves static hosting.

## 8. Record evidence and commit locally

After all gates pass, record the actual tool versions, date, command outcomes, V1 row, permissions and browser message in PROJECT_STATUS.md. Record actual Docker image IDs/digests and any outstanding security findings. If using the earlier ZIP, it contains the status at the time it was packaged. Close the gate only after reviewing the local evidence. No remote or GitHub push is required.

```powershell
git rev-parse --show-toplevel
```

If Git reports “not a git repository”, run `git init -b main` from the project root. If a path is printed, confirm it is this project before staging. Then run:

```powershell
git check-ignore .env frontend/node_modules backend/target
git add -- .
git diff --cached --check
git diff --cached --name-only
git ls-files -- frontend/package-lock.json
git ls-files -- .env
```

Review the staged names: package-lock.json must appear; the final command for .env must print nothing. Inspect unexpected files before committing. Once satisfied:

```powershell
git commit -m "build: verify MedQueue Phase 1 foundation"
git status --short --branch
git log -1 --oneline
docker compose down
```

Expect a commit hash and a clean working tree. If Git asks for author identity, set your chosen name and email using repository-local git config user.name and git config user.email, then retry the commit. Normal Compose shutdown preserves the database. Phase 2 requires separate approval.
