#!/bin/sh
set -eu
: "${UAT_DB_HOST:?}" "${UAT_DB_PORT:?}" "${UAT_DB_NAME:?}" "${KLKT_V2_DB_USER:?}" "${KLKT_V2_DB_PASSWORD:?}" "${RENDER_EXTERNAL_URL:?}"
case "$UAT_DB_HOST" in *[!a-zA-Z0-9.-]*|'') exit 2;; esac
case "$UAT_DB_PORT" in *[!0-9]*|'') exit 2;; esac
case "$UAT_DB_NAME" in *[!a-zA-Z0-9_-]*|'') echo 'Invalid UAT_DB_NAME' >&2; exit 2;; esac
tls='sslmode=require'
if [ -n "${UAT_DB_CA_PEM:-}" ]; then
  umask 077
  cert=$(mktemp)
  printf '%s\n' "$UAT_DB_CA_PEM" > "$cert"
  tls="sslmode=verify-full&sslrootcert=$cert"
fi
export KLKT_V2_DB_URL="jdbc:postgresql://$UAT_DB_HOST:$UAT_DB_PORT/$UAT_DB_NAME?$tls"
export KLKT_V2_WEB_ORIGIN="$RENDER_EXTERNAL_URL"
export SERVER_PORT="${PORT:-10000}"
exec java -XX:MaxRAMPercentage=48 -Xss512k -jar /app/app.jar
