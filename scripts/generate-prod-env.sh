#!/usr/bin/env bash
# Generates the production .env on the SERVER with fresh random secrets.
#   - never reuses local/dev secrets (nothing is copied, everything is generated here)
#   - asks only for DOMAIN and the platform admin username
#   - refuses to overwrite an existing .env; file is created with mode 600
#   - secrets are hex (safe inside URIs, YAML and shells); nothing secret is printed
#
# Usage (from the project directory):  bash scripts/generate-prod-env.sh
set -euo pipefail

cd "$(dirname "$0")/.."
ENV_FILE=".env"

if [ -e "$ENV_FILE" ]; then
  echo "ERROR: $ENV_FILE already exists. Refusing to overwrite it (it holds the database passwords of a running stack)." >&2
  echo "       Move it away first if you really want new secrets for a NEW installation." >&2
  exit 1
fi
command -v openssl >/dev/null 2>&1 || { echo "ERROR: openssl is required (sudo apt install -y openssl)" >&2; exit 1; }

rand() { openssl rand -hex "$1"; }   # $1 bytes -> 2*$1 hex characters

read -r -p "Public domain for the API gateway (e.g. api.example.com): " DOMAIN
if ! [[ "$DOMAIN" =~ ^[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?(\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)+$ ]]; then
  echo "ERROR: '$DOMAIN' is not a valid hostname." >&2; exit 1
fi

# AUD-1: the platform admin account is created by Flyway (V3__seed_platform_accounts.sql) as "Syed-Ayan".
# API-Management only REPLACES the password of an existing account and refuses to start if the name does not exist.
echo "The platform admin username must match the account seeded by the database migration (default: Syed-Ayan)."
read -r -p "Platform admin username [Syed-Ayan]: " ADMIN_USER
ADMIN_USER="${ADMIN_USER:-Syed-Ayan}"
if ! [[ "$ADMIN_USER" =~ ^[A-Za-z0-9._-]{4,100}$ ]]; then
  echo "ERROR: username must be 4-100 characters: letters, digits, . _ -" >&2; exit 1
fi

umask 077
cat > "$ENV_FILE" <<EOF
# FluxGateShield production environment - generated $(date -u +%Y-%m-%dT%H:%M:%SZ) by scripts/generate-prod-env.sh
# KEEP THIS FILE SECRET (mode 600). Back it up somewhere safe: without it the databases cannot be opened.
COMPOSE_FILE=compose.prod.yaml
COMPOSE_PROJECT_NAME=fluxgateshield

DOMAIN=${DOMAIN}
GRAFANA_DOMAIN=
GRAFANA_BASIC_AUTH_USER=
GRAFANA_BASIC_AUTH_HASH=

MYSQL_ROOT_PASSWORD=$(rand 24)
FLUXGATESHIELD_DB_USERNAME=fluxgate
FLUXGATESHIELD_DB_PASSWORD=$(rand 24)

MONGO_ROOT_USERNAME=fgsroot
MONGO_ROOT_PASSWORD=$(rand 24)
ANALYTICS_MONGO_USERNAME=fgs_analytics
ANALYTICS_MONGO_PASSWORD=$(rand 24)

FLUXGATESHIELD_REDIS_PASSWORD=$(rand 24)

FLUXGATESHIELD_JWT_SECRET=$(rand 32)
FLUXGATESHIELD_JWT_PREVIOUS_SECRETS=

FLUXGATESHIELD_GATEWAY_USERNAME=gateway-service
FLUXGATESHIELD_GATEWAY_PASSWORD=$(rand 24)

FLUXGATESHIELD_ADMIN_USERNAME=${ADMIN_USER}
FLUXGATESHIELD_ADMIN_PASSWORD=$(rand 16)

GRAFANA_ADMIN_PASSWORD=$(rand 16)
EOF
chmod 600 "$ENV_FILE"

echo "Created $ENV_FILE (mode 600) with new random secrets for $DOMAIN."
echo "Admin login: user '$ADMIN_USER'. Show the admin password ONCE when you need it with:"
echo "    grep '^FLUXGATESHIELD_ADMIN_PASSWORD=' .env"
echo "Next: docker compose up -d --build   (see DEPLOYMENT.md)"
