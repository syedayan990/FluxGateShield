# certs/

Certificates are mounted read-only into the gateway container at `/certs`. They are **not** committed
(`*.p12` is in `.gitignore`).

| File | Used by | Create (dev) |
|---|---|---|
| `gateway.p12` | profile `tls` (HTTPS on 8443) | `scripts/generate-dev-certs.sh` |
| `gateway-client.p12` | profile `upstream-mtls` (client certificate for backends) | from your internal CA |
| `upstream-truststore.p12` | profile `upstream-mtls` (trusted backend CAs) | from your internal CA |
