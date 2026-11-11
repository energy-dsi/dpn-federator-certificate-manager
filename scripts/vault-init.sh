#!/usr/bin/env bash
# =============================================================================
# vault-init.sh  —  DPN Platform (Vault init helper)
#
# Reconstructed from the ADO 'vault-https-cd → VaultInit' stage. Env-var contract
# matches the ADO script, so the original .pipelines/scripts version is a drop-in.
#
# Runs on the RUNNER (uses kubectl exec into the Vault pod for all vault ops, and
# az/aws CLI for the secrets backend). The Vault pod auto-unseals via the seal
# stanza in vault.hcl (Azure Key Vault or AWS KMS), so `operator init` produces
# RECOVERY keys (not unseal keys).
#
# Idempotent — safe to run on an already-initialised Vault:
#   - initialises Vault only if not already initialised
#   - enables KV v2 at $KV_MOUNT only if not already enabled
#   - enables a file audit device (file_path=stdout, as in ADO) only if not already enabled
#
# Inputs (environment):
#   NAMESPACE          target namespace                          [required]
#   VAULT_POD_LABEL    pod selector, e.g. app=dpn-vault-https    [required]
#   KV_MOUNT           KV v2 mount path, e.g. pki-client         [default: pki-client]
#   CLOUD              azure | aws — selects the secrets backend [default: azure]
#   AKV_NAME           Azure Key Vault name (root-token store)   [required if STORE_ROOT_TOKEN=true and CLOUD=azure]
#   SECRET_NAME        AKV secret name for root token            [default: VAULT-TOKEN]
#   AWS_SECRET_NAME    Secrets Manager secret name for root token
#                        [default: dpn/<environment>-<cluster>/vault-https/VAULT_TOKEN via $AWS_SECRET_NAME]
#   STORE_ROOT_TOKEN   true|false — store root token in the secrets backend [default: false]
#   INIT_FILE          path to write root token + recovery keys  [default: ./vault-init.txt]
# =============================================================================
set -euo pipefail

: "${NAMESPACE:?NAMESPACE is required}"
: "${VAULT_POD_LABEL:?VAULT_POD_LABEL is required}"
KV_MOUNT="${KV_MOUNT:-pki-client}"
CLOUD="${CLOUD:-azure}"
SECRET_NAME="${SECRET_NAME:-VAULT-TOKEN}"
STORE_ROOT_TOKEN="${STORE_ROOT_TOKEN:-false}"
INIT_FILE="${INIT_FILE:-./vault-init.txt}"
# The AKV "maximum validity period" governance policy rejects secrets with no
# expiry, and any expiry beyond its cap. 365 days (1 year) is within the cap
# (other secrets in these vaults carry >1 year validity). Override via env if needed.
# Not applicable to AWS Secrets Manager, which has no forced-expiry policy.
TOKEN_EXPIRY_DAYS="${TOKEN_EXPIRY_DAYS:-365}"

# vault CLI runs inside the pod; HTTPS listener with self-signed cert -> skip verify
POD="$(kubectl get pod -n "$NAMESPACE" -l "$VAULT_POD_LABEL" \
  -o jsonpath='{.items[0].metadata.name}')"
if [ -z "$POD" ]; then
  echo "::error::No vault pod found ($VAULT_POD_LABEL) in namespace $NAMESPACE"
  exit 1
fi
echo "Using vault pod: $POD"

# Helper: exec a vault command inside the pod
vex() {
  kubectl exec -n "$NAMESPACE" "$POD" -- \
    sh -c "VAULT_ADDR=https://127.0.0.1:8200 VAULT_SKIP_VERIFY=true $*"
}

# ---------------------------------------------------------------------------
# 0) Helpers + wait for Vault to answer (mirrors ADO vault-init.sh steps 1-2).
#    The pod can report Ready before the listener serves (the chart has no
#    readiness probe), and `vault status` exits 2 when Vault is sealed or not
#    initialised. So: capture its output, never let its exit code fail the script,
#    and test the captured text (here-strings, not a pipe into `grep -q`, which
#    can trip `set -o pipefail` through SIGPIPE).
# ---------------------------------------------------------------------------
vstatus() { vex 'vault status -format=json' 2>/dev/null || true; }

wait_unsealed() {
  local i s
  for i in $(seq 1 12); do
    s="$(vstatus)"
    if grep -q '"sealed": false' <<<"$s"; then
      echo "Vault is unsealed."
      return 0
    fi
    echo "Attempt $i/12 - still sealed, waiting 10s..."
    sleep 10
  done
  echo "::error::Vault did not unseal after 120s. Check the seal configuration (KMS / Key Vault) and the pod identity permissions."
  return 1
}

echo "Waiting for Vault to answer..."
VAULT_UP=false
for i in $(seq 1 12); do
  STATUS="$(vstatus)"
  if grep -q '"initialized"' <<<"$STATUS"; then
    echo "Vault is up."
    VAULT_UP=true
    break
  fi
  echo "Attempt $i/12 - waiting 10s..."
  sleep 10
done
if [ "$VAULT_UP" != "true" ]; then
  echo "::error::Vault did not answer after 120s. Check pod logs: kubectl logs -n $NAMESPACE $POD"
  exit 1
fi

# ---------------------------------------------------------------------------
# 1) Initialise (only if needed).  Auto-unseal => recovery keys.
# ---------------------------------------------------------------------------
ROOT_TOKEN=""
if grep -q '"initialized": true' <<<"$STATUS"; then
  echo "Vault already initialised — skipping operator init."
else
  echo "Initialising Vault (recovery mode, auto-unseal)..."
  INIT_JSON="$(vex 'vault operator init -recovery-shares=5 -recovery-threshold=3 -format=json')"

  ROOT_TOKEN="$(printf '%s' "$INIT_JSON" | jq -r '.root_token')"

  # Persist init material as a workflow artifact (root token + recovery keys)
  {
    echo "# Vault init output — store securely, then delete this artifact."
    echo "root_token=$ROOT_TOKEN"
    printf '%s' "$INIT_JSON" | jq -r '.recovery_keys_b64[]?' \
      | nl -ba -w2 -s': recovery_key_b64=' 2>/dev/null || \
      printf '%s' "$INIT_JSON" | jq -r '.recovery_keys_b64[]?'
  } > "$INIT_FILE"
  echo "Init material written to $INIT_FILE"

  # Optionally store the root token in the cloud secrets backend.
  # Azure: Key Vault requires an expiry, or the "Secrets should have the
  #   specified maximum validity period" governance policy rejects it with
  #   ForbiddenByGovernancePolicy.
  # AWS: Secrets Manager has no forced-expiry policy.
  if [ "$STORE_ROOT_TOKEN" = "true" ]; then
    if [ "$CLOUD" = "aws" ]; then
      : "${AWS_SECRET_NAME:?AWS_SECRET_NAME is required when STORE_ROOT_TOKEN=true and CLOUD=aws}"
      if aws secretsmanager describe-secret --secret-id "$AWS_SECRET_NAME" >/dev/null 2>&1; then
        aws secretsmanager put-secret-value --secret-id "$AWS_SECRET_NAME" --secret-string "$ROOT_TOKEN" >/dev/null
      else
        aws secretsmanager create-secret --name "$AWS_SECRET_NAME" --secret-string "$ROOT_TOKEN" >/dev/null
      fi
      echo "Root token stored in Secrets Manager as $AWS_SECRET_NAME"
    else
      : "${AKV_NAME:?AKV_NAME is required when STORE_ROOT_TOKEN=true and CLOUD=azure}"
      EXPIRY="$(date -u -d "+${TOKEN_EXPIRY_DAYS} days" '+%Y-%m-%dT%H:%M:%SZ')"
      echo "Storing $SECRET_NAME with expiry $EXPIRY (${TOKEN_EXPIRY_DAYS} days)"
      az keyvault secret set \
        --vault-name "$AKV_NAME" \
        --name "$SECRET_NAME" \
        --value "$ROOT_TOKEN" \
        --expires "$EXPIRY" \
        --output none
      echo "Root token stored in Key Vault $AKV_NAME as $SECRET_NAME"
    fi
  fi
fi

# ---------------------------------------------------------------------------
# 1b) Wait for auto-unseal (fresh init AND already-initialised-but-sealed).
#      ADO fails here with a clear message instead of failing later on the
#      first Vault command.
# ---------------------------------------------------------------------------
wait_unsealed

# ---------------------------------------------------------------------------
# 2) Resolve a root token to authenticate the post-init config below.
#    Use the fresh token if we just initialised; otherwise pull from the
#    secrets backend.
# ---------------------------------------------------------------------------
if [ -z "$ROOT_TOKEN" ]; then
  if [ "$CLOUD" = "aws" ]; then
    if [ -n "${AWS_SECRET_NAME:-}" ]; then
      ROOT_TOKEN="$(aws secretsmanager get-secret-value \
        --secret-id "$AWS_SECRET_NAME" \
        --query "SecretString" --output text 2>/dev/null || true)"
    fi
  else
    if [ -n "${AKV_NAME:-}" ]; then
      ROOT_TOKEN="$(az keyvault secret show \
        --vault-name "$AKV_NAME" --name "$SECRET_NAME" \
        --query value -o tsv 2>/dev/null || true)"
    fi
  fi
fi

if [ -z "$ROOT_TOKEN" ]; then
  if [ "$CLOUD" = "aws" ]; then
    echo "::warning::No root token available (vault already initialised and no token in Secrets Manager)."
    echo "::warning::Skipping KV-v2 + audit enablement. Provide $AWS_SECRET_NAME in Secrets Manager to enable."
  else
    echo "::warning::No root token available (vault already initialised and no token in AKV)."
    echo "::warning::Skipping KV-v2 + audit enablement. Provide $SECRET_NAME in $AKV_NAME to enable."
  fi
  exit 0
fi

# ---------------------------------------------------------------------------
# 3) Enable KV v2 at $KV_MOUNT (idempotent)
# ---------------------------------------------------------------------------
if vex "VAULT_TOKEN='$ROOT_TOKEN' vault secrets list -format=json" \
     | jq -e --arg m "$KV_MOUNT/" 'has($m)' >/dev/null; then
  echo "KV v2 already enabled at $KV_MOUNT"
else
  echo "Enabling KV v2 at $KV_MOUNT"
  vex "VAULT_TOKEN='$ROOT_TOKEN' vault secrets enable -path=$KV_MOUNT kv-v2"
fi

# ---------------------------------------------------------------------------
# 4) Enable file audit device writing to stdout, as ADO does (idempotent)
# ---------------------------------------------------------------------------
if vex "VAULT_TOKEN='$ROOT_TOKEN' vault audit list -format=json" \
     | jq -e 'has("file/")' >/dev/null 2>&1; then
  echo "Audit device 'file/' already enabled"
  echo "(If it was created earlier with file_path=/vault/file/audit.log, it keeps that path:"
  echo " run 'vault audit disable file/' then re-run this step to switch it to stdout.)"
else
  echo "Enabling file audit device (file_path=stdout)"
  vex "VAULT_TOKEN='$ROOT_TOKEN' vault audit enable file file_path=stdout" || \
    echo "::warning::Could not enable audit device (continuing)"
fi

echo "Vault init/config complete."
