#!/usr/bin/env sh
# =============================================================================
# load-bootstrap-bundle.sh  —  DPN Platform (Vault load-bundle PART 2 helper)
#
# Field names + paths per the DSI "DPN Vault Service Configuration" docs
# (Step 4a) — this is the authoritative contract certificate-manager reads back.
#
# Runs INSIDE the Vault pod (kubectl-cp'd there by the workflow). Loads the
# DSM-signed client bundle into the certificate-manager KV paths so
# certificate-manager can build its keystore/truststore and self-enrol.
#
# Reads (all in the pod's /tmp, placed there by the workflow):
#   $KEY_FILE            private key   (default: /tmp/bootstrap.key)
#   $PUB_FILE            public key    (default: /tmp/bootstrap.pub — derived on the runner)
#   /tmp/certificate.pem signed cert
#   /tmp/ca-chain.pem    CA chain
#
# Writes (KV v2 at $KV_MOUNT, base $KV_BASE):
#   $KV_MOUNT/$KV_BASE/keypair       fields: privateKey, publicKey
#   $KV_MOUNT/$KV_BASE/certificate   field:  certificate
#   $KV_MOUNT/$KV_BASE/ca-chain      field:  chain
#
# Inputs (environment):
#   VAULT_TOKEN   Vault root/privileged token       [required]
#   KV_MOUNT      KV v2 mount path                   [default: pki-client]
#   KV_BASE       base path under the mount          [default: node-net/client]
#   KEY_FILE      path to the private key file       [default: /tmp/bootstrap.key]
#   PUB_FILE      path to the public key file        [default: /tmp/bootstrap.pub]
# =============================================================================
set -eu

: "${VAULT_TOKEN:?VAULT_TOKEN is required}"
KV_MOUNT="${KV_MOUNT:-pki-client}"
KV_BASE="${KV_BASE:-node-net/client}"
KEY_FILE="${KEY_FILE:-/tmp/bootstrap.key}"
PUB_FILE="${PUB_FILE:-/tmp/bootstrap.pub}"
CERT_FILE="/tmp/certificate.pem"
CHAIN_FILE="/tmp/ca-chain.pem"

export VAULT_ADDR="https://127.0.0.1:8200"
export VAULT_SKIP_VERIFY="true"
export VAULT_TOKEN

for f in "$KEY_FILE" "$PUB_FILE" "$CERT_FILE" "$CHAIN_FILE"; do
  if [ ! -s "$f" ]; then
    echo "ERROR: required bundle file missing or empty: $f" >&2
    exit 1
  fi
done

echo "Writing $KV_MOUNT/$KV_BASE/keypair"
vault kv put "$KV_MOUNT/$KV_BASE/keypair"     privateKey=@"$KEY_FILE" publicKey=@"$PUB_FILE"

echo "Writing $KV_MOUNT/$KV_BASE/certificate"
vault kv put "$KV_MOUNT/$KV_BASE/certificate" certificate=@"$CERT_FILE"

echo "Writing $KV_MOUNT/$KV_BASE/ca-chain"
vault kv put "$KV_MOUNT/$KV_BASE/ca-chain"    chain=@"$CHAIN_FILE"

echo "Bundle loaded into $KV_MOUNT/$KV_BASE/{keypair,certificate,ca-chain}"
