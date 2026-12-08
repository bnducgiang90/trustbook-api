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
# Links in mail and CORS use the public domain when one is set.
export KLKT_V2_WEB_ORIGIN="${TRUSTBOOK_PUBLIC_URL:-$RENDER_EXTERNAL_URL}"
export SERVER_PORT="${PORT:-10000}"
# Production refuses to start without its integration keys and mail settings (docs/deploy-checklist.md).
if [ "${TRUSTBOOK_ENV:-uat}" = "prod" ]; then
  for name in TRUSTBOOK_SETTLEMENT_KEY TRUSTBOOK_ENROLLMENT_KEY TRUSTBOOK_INVOICE_KEY; do
    value=$(printenv "$name" || true)
    if [ "${#value}" -lt 32 ]; then echo "$name must be at least 32 characters" >&2; exit 2; fi
  done
  : "${TRUSTBOOK_MAIL_FROM:?}"
  if [ "${TRUSTBOOK_MAIL_TRANSPORT:-smtp}" = "brevo" ]; then
    : "${TRUSTBOOK_BREVO_API_KEY:?}"
  else
    : "${SPRING_MAIL_HOST:?}" "${SPRING_MAIL_PORT:?}" "${SPRING_MAIL_USERNAME:?}" "${SPRING_MAIL_PASSWORD:?}"
  fi
  if [ "${TRUSTBOOK_SERVICE_MAIL:-true}" != "true" ]; then echo 'TRUSTBOOK_SERVICE_MAIL must be true in production' >&2; exit 2; fi
  if [ -n "${TRUSTBOOK_MAIL_ALLOW:-}" ]; then echo 'TRUSTBOOK_MAIL_ALLOW must be empty in production' >&2; exit 2; fi
  if [ -z "${UAT_DB_CA_PEM:-}" ]; then echo 'UAT_DB_CA_PEM is required in production (sslmode=verify-full)' >&2; exit 2; fi
fi
exec java -XX:MaxRAMPercentage=48 -Xss512k -jar /app/app.jar
