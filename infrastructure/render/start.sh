#!/bin/bash
set -euo pipefail
invalid() { echo "Invalid or missing Render configuration: $1" >&2; exit 64; }
[[ ${PORT:-} =~ ^[1-9][0-9]{3,4}$ ]] && (( PORT >= 1024 && PORT <= 65535 && PORT != 8080 && PORT != 8081 )) || invalid PORT
[[ ${RENDER_EXTERNAL_HOSTNAME:-} =~ ^[a-z0-9-]+\.onrender\.com$ ]] || invalid RENDER_EXTERNAL_HOSTNAME
[[ ${NEON_HOST:-} =~ ^ep-[a-z0-9-]+\.[a-z0-9.-]+\.neon\.tech$ && $NEON_HOST != *-pooler.* ]] || invalid NEON_HOST
[[ -n ${APP_DB_PASSWORD:-} && -n ${MIGRATION_DB_PASSWORD:-} && $APP_DB_PASSWORD != "$MIGRATION_DB_PASSWORD" ]] || invalid passwords
export DB_URL="jdbc:postgresql://$NEON_HOST:5432/neondb?currentSchema=medqueue&sslmode=verify-full&sslrootcert=/etc/ssl/certs/ca-certificates.crt"
export MEDQUEUE_BROWSER_ORIGIN="https://$RENDER_EXTERNAL_HOSTNAME"
unset TWILIO_ACCOUNT_SID TWILIO_AUTH_TOKEN TWILIO_VERIFY_SERVICE_SID MEDQUEUE_VERIFY_FIXTURE
jvm=(-Xms32m -Xmx192m -Xss512k -XX:+UseSerialGC -XX:ActiveProcessorCount=1 -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=32m -XX:+ExitOnOutOfMemoryError)
if [[ ${1:-} == bootstrap-admin ]]; then
    exec java "${jvm[@]}" -jar /srv/app.jar --spring.profiles.active=bootstrap-admin --spring.flyway.enabled=false
fi
# Encrypt the loopback hop so the existing HTTPS-only browser policy stays intact.
umask 077
tls=$(mktemp -d /tmp/medqueue-tls.XXXXXXXX)
export SERVER_SSL_KEY_STORE_PASSWORD=$(openssl rand -hex 32)
openssl req -x509 -newkey rsa:2048 -nodes -days 365 -subj /CN=localhost \
    -addext subjectAltName=DNS:localhost -keyout "$tls/key" -out "$tls/cert" 2>/dev/null
openssl pkcs12 -export -inkey "$tls/key" -in "$tls/cert" -out "$tls/server.p12" \
    -passout env:SERVER_SSL_KEY_STORE_PASSWORD
export SERVER_SSL_KEY_STORE="file:$tls/server.p12"
sed -e "s|@CERT@|$tls/cert|g" -e "s/@PORT@/$PORT/g" -e "s/@HOST@/$RENDER_EXTERNAL_HOSTNAME/g" /srv/render/nginx.conf > /tmp/medqueue-nginx.conf
nginx -t -c /tmp/medqueue-nginx.conf
java "${jvm[@]}" -jar /srv/app.jar --spring.profiles.active=render \
    --server.address=127.0.0.1 --server.port=8080 --management.server.address=127.0.0.1 \
    --server.ssl.enabled=true --server.ssl.key-store-type=PKCS12 --management.server.ssl.enabled=false \
    --server.tomcat.threads.max=16 --server.tomcat.threads.min-spare=2 \
    --spring.datasource.hikari.maximum-pool-size=4 --spring.datasource.hikari.minimum-idle=0 &
backend=$!
nginx -c /tmp/medqueue-nginx.conf -g 'daemon off;' &
gateway=$!
stop() { kill -TERM "$backend" "$gateway" 2>/dev/null || true; wait || true; }
trap 'stop; exit 0' TERM INT
wait -n && result=1 || result=$?
stop
exit "$result"
