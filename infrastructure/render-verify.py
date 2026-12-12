"""Exercise the reviewed image on a fresh internal network. Retain all Docker resources."""
import http.client
import json
import os
import secrets
import subprocess
import sys
import tempfile
import time
from pathlib import Path

image = sys.argv[1] if len(sys.argv) == 2 else "medqueue-render-review:verified"
prefix = "mq-render-" + secrets.token_hex(6)
db, web = prefix + "-db", prefix + "-web"
host = "ep-review.ap-southeast-1.aws.neon.tech"
env = os.environ.copy()
for key in ("POSTGRES_PASSWORD", "APP_DB_PASSWORD", "MIGRATION_DB_PASSWORD"):
    env[key] = secrets.token_urlsafe(32)


def docker(*args, stdin=None):
    return subprocess.run(["docker", *args], env=env, input=stdin.encode() if stdin else None, capture_output=True,
                          check=True, timeout=180).stdout.decode().strip()


def request(method, path, body=None, headers=None):
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
    try:
        conn.request(method, path, body, headers or {})
        response = conn.getresponse()
        return response.status, response.headers, response.read()
    finally:
        conn.close()


if not __debug__:
    raise RuntimeError("Verification requires enabled assertions")
print("Retaining verification resources under", prefix, flush=True)
docker("network", "create", "--internal", prefix)
try:
    docker("run", "-d", "--name", db, "--network", prefix, "--network-alias", host,
           "-e", "POSTGRES_PASSWORD", "-e", "POSTGRES_DB=neondb", "postgres:18.7",
           "postgres")
    for attempt in range(90):
        try:
            docker("exec", db, "pg_isready", "-h", "127.0.0.1")
            break
        except subprocess.CalledProcessError:
            pass
        time.sleep(1)
    roles = (Path(__file__).resolve().parents[1] / "infrastructure/postgres/01-roles.sh").read_text()
    docker("exec", "-i", "-e", "APP_DB_PASSWORD", "-e", "MIGRATION_DB_PASSWORD",
           "-e", "POSTGRES_USER=postgres", db, "sh", stdin=roles.replace("ALTER DATABASE medqueue", "ALTER DATABASE neondb"))
    docker("exec", "-u", "postgres", db, "sh", "-ec",
           f"openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN={host} "
           f"-addext subjectAltName=DNS:{host} -keyout /tmp/key -out /tmp/cert 2>/dev/null && chmod 600 /tmp/key")
    # Use a reload so verification never restarts an existing server.
    for setting in ("ssl_cert_file='/tmp/cert'", "ssl_key_file='/tmp/key'", "ssl=on"):
        docker("exec", db, "psql", "-U", "postgres", "-c", "ALTER SYSTEM SET " + setting)
    docker("exec", db, "psql", "-U", "postgres", "-c", "SELECT pg_reload_conf()")
    with tempfile.TemporaryDirectory() as tmp:
        cert = Path(tmp, "ca.crt")
        docker("cp", db + ":/tmp/cert", str(cert))
        docker("create", "--name", web, "--memory=512m", "--memory-swap=512m",
               "--network", "bridge", "-p", "127.0.0.1::10999", "-e", "PORT=10999",
               "-e", "RENDER_EXTERNAL_HOSTNAME=review.onrender.com", "-e", "NEON_HOST=" + host,
               "-e", "APP_DB_PASSWORD", "-e", "MIGRATION_DB_PASSWORD", image)
        docker("cp", str(cert), web + ":/etc/ssl/certs/ca-certificates.crt")
        docker("network", "connect", prefix, web)
        docker("start", web)
    port = int(docker("port", web, "10999/tcp").rsplit(":", 1)[1])
    for _ in range(90):
        try:
            status, _, body = request("GET", "/status")
            if status == 200 and json.loads(body)["status"] == "UP":
                break
        except OSError:
            pass
        time.sleep(1)
    else:
        raise RuntimeError("Readiness timed out")
    assert request("GET", "/actuator/health")[0] == 404
    assert request("GET", "/assets/missing.js")[0] == 404
    assert request("GET", "/about")[2] == request("GET", "/")[2]
    assert request("GET", "/api/v1/me")[0] == 401
    status, headers, _ = request("GET", "/api/v1/auth/csrf", headers={"X-Forwarded-Proto": "http"})
    assert status == 200 and headers["Strict-Transport-Security"] and headers["Content-Security-Policy"]
    cookie = headers["Set-Cookie"]
    assert "__Host-MEDQUEUE_SESSION=" in cookie and "Secure" in cookie and "HttpOnly" in cookie
    assert request("POST", "/api/v1/auth/login", "{}", {"Origin": "https://foreign.example"})[0] == 403
    assert request("POST", "/api/v1/auth/login", "{}", {"Origin": "https://review.onrender.com"})[0] == 403
    assert request("POST", "/api/v1/auth/login", "x" * 4097)[0] == 413
    assert docker("exec", db, "psql", "-U", "postgres", "-d", "neondb", "-Atc",
                  "select count(*) from medqueue.flyway_schema_history where success") == "12"
    print("Container checks passed.", docker("stats", "--no-stream", "--format", "{{.MemUsage}}", web))
finally:
    for name in (web, db):
        subprocess.run(["docker", "stop", name], capture_output=True, timeout=60)


