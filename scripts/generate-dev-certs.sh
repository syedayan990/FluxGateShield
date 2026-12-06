#!/usr/bin/env bash
# NEW - creates a SELF-SIGNED certificate for local HTTPS testing (profile "tls").
# Needs "keytool" (comes with every JDK). Run from the project root:  bash scripts/generate-dev-certs.sh
# Browsers / curl will warn because it is self-signed: use  curl -k https://localhost:8443/...
set -euo pipefail
cd "$(dirname "$0")/.."
PASSWORD=$(grep '^GATEWAY_TLS_KEYSTORE_PASSWORD=' .env | cut -d= -f2-)
mkdir -p certs
rm -f certs/gateway.p12
keytool -genkeypair -alias gateway -keyalg RSA -keysize 2048 -validity 365 \
  -dname "CN=localhost, OU=FluxGateShield, O=Dev" \
  -ext "SAN=dns:localhost,dns:smart-gateway,ip:127.0.0.1" \
  -storetype PKCS12 -keystore certs/gateway.p12 -storepass "$PASSWORD"
echo "created certs/gateway.p12 - now set GATEWAY_SPRING_PROFILES=tls in .env and restart the gateway"
