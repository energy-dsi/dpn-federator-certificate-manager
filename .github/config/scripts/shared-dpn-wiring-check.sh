#!/usr/bin/env bash
# =============================================================================
# Shared DPN wiring check (Azure + AWS)
#
# Verifies that ONE rendered shared DPN instance (helm template output of a
# certificate-manager, federator server/client or REST federator release) is
# wired only to its OWN Vault and credentials - never the primary's or another
# instance's:
#   1. every Vault URI         -> https://dpn-vault-https-<NN>.<ns>...:8200
#   2. every Vault secret ref  -> K8s Secret certificate-manager-<NN>-secrets
#   3. every credential object (cloud specific, chosen by --cloud):
#        azure -> Key Vault objects  VAULT-APPROLE-SECRET-ID-<NN> / VAULT-TOKEN-<NN>
#        aws   -> Secrets Manager    <prefix>/certificate-manager-<NN>/VAULT_APPROLE_SECRET_ID
#                                    or <prefix>/certificate-manager-<NN>/VAULT_TOKEN
#   4. one DSM client id      (optionally == --expect-client-id)
#   5. one AppRole role id    (optionally == --expect-role-id: the role_id
#                              dpn-vault-https-<NN> reports, or the stored
#                              VAULT_APPROLE_ROLE_ID)
#
# Cloud selection: --cloud azure|aws, else the CLOUD env var (set by the GitHub
# workflows from the cloud login input), else auto-detected from the rendered
# YAML (a SecretProviderClass with `provider: aws` => aws, otherwise azure).
# Secrets Manager prefix: --secret-prefix, else the SECRET_PREFIX env var.
#
# Usage:
#   shared-dpn-wiring-check.sh --rendered <file> --instance <NN> --label <name> \
#     [--cloud azure|aws] [--secret-prefix dpn/<env>-<cluster>] \
#     [--expect-client-id <id>] [--expect-role-id <id>]
# Exit 1 (with ::error:: lines) on any mismatch.
#
# The Azure DevOps copy (.pipelines/scripts/shared-dpn-wiring-check.sh) is the
# Azure-only variant that emits ##[error] instead of ::error::.
# =============================================================================
set -euo pipefail

RENDERED="" N="" LABEL="instance" CLOUD_ARG="${CLOUD:-}" PREFIX="${SECRET_PREFIX:-}" EXP_CLIENT="" EXP_ROLE=""
while [ $# -gt 0 ]; do
  case "$1" in
    --rendered)         RENDERED="$2"; shift 2 ;;
    --instance)         N="$2"; shift 2 ;;
    --label)            LABEL="$2"; shift 2 ;;
    --cloud)            CLOUD_ARG="$2"; shift 2 ;;
    --secret-prefix)    PREFIX="$2"; shift 2 ;;
    --expect-client-id) EXP_CLIENT="$2"; shift 2 ;;
    --expect-role-id)   EXP_ROLE="$2"; shift 2 ;;
    *) echo "::error::unknown argument: $1"; exit 2 ;;
  esac
done
if [ -z "$RENDERED" ] || [ ! -s "$RENDERED" ] || [ -z "$N" ]; then
  echo "::error::usage: $0 --rendered <file> --instance <NN> --label <name> [--cloud azure|aws] [--secret-prefix P] [--expect-client-id ID] [--expect-role-id ID]"
  exit 2
fi

FAIL=0
err() { echo "::error::[$LABEL $N] $*"; FAIL=1; }
ok()  { echo "  [OK] [$LABEL $N] $*"; }

# Comment lines in templates/values mention primary names on purpose; ignore them.
BODY=$(grep -vE '^[[:space:]]*#' "$RENDERED" || true)

# Resolve the cloud: explicit/env first, then infer from the rendered output.
CLOUD_ARG=$(printf '%s' "$CLOUD_ARG" | tr '[:upper:]' '[:lower:]')
if [ -z "$CLOUD_ARG" ]; then
  if printf '%s\n' "$BODY" | grep -qE '^[[:space:]]*provider:[[:space:]]*"?aws"?[[:space:]]*$'; then
    CLOUD_ARG="aws"
  else
    CLOUD_ARG="azure"
  fi
fi
case "$CLOUD_ARG" in
  azure|aws) ;;
  *) echo "::error::[$LABEL $N] unsupported cloud '$CLOUD_ARG' (expected azure or aws)"; exit 2 ;;
esac
echo "  [..] [$LABEL $N] cloud=$CLOUD_ARG"

# 1. Vault URIs
VAULT_HOST="dpn-vault-https-$N"
URIS=$(printf '%s\n' "$BODY" | grep -oE 'https://[A-Za-z0-9.-]+:8200' | sort -u || true)
if [ -z "$URIS" ]; then
  err "no Vault URI rendered"
else
  for u in $URIS; do
    case "$u" in
      "https://$VAULT_HOST."*|"https://$VAULT_HOST:"*) ok "Vault URI $u" ;;
      *) err "points at the WRONG Vault: $u (expected https://$VAULT_HOST.<namespace>.svc.cluster.local:8200)" ;;
    esac
  done
fi

# 2. Kubernetes Secret holding the Vault credential
SECRETS=$(printf '%s\n' "$BODY" | grep -oE 'certificate-manager(-[0-9]+)?-secrets' | sort -u || true)
if [ -z "$SECRETS" ]; then
  err "no certificate-manager-*-secrets reference rendered"
fi
for s in $SECRETS; do
  if [ "$s" = "certificate-manager-$N-secrets" ]; then ok "Vault credential Secret $s"
  else err "uses the WRONG Vault credential Secret: $s (expected certificate-manager-$N-secrets)"; fi
done

# 3. Credential objects (only rendered by certificate-manager's SecretProviderClass)
if [ "$CLOUD_ARG" = "aws" ]; then
  # Secrets Manager objects (SecretProviderClass, provider aws)
  OBJECTS=$(printf '%s\n' "$BODY" \
    | sed -nE 's/^[[:space:]]*-?[[:space:]]*objectName:[[:space:]]*"?([^"[:space:]]+)"?.*/\1/p' \
    | grep -E '/(VAULT_APPROLE_SECRET_ID|VAULT_TOKEN)$' | sort -u || true)
  if [ -z "$OBJECTS" ]; then
    err "no Secrets Manager VAULT_APPROLE_SECRET_ID / VAULT_TOKEN object rendered (is secretsManager.enabled true?)"
  fi
  for o in $OBJECTS; do
    want="certificate-manager-$N/"
    case "$o" in
      *"/$want"*|"$want"*)
        if [ -n "$PREFIX" ] && [ "${o#"$PREFIX"/}" = "$o" ]; then
          err "pulls a Secrets Manager object outside prefix $PREFIX: $o"
        else
          ok "Secrets Manager object $o"
        fi ;;
      *) err "pulls the WRONG Secrets Manager object: $o (expected .../certificate-manager-$N/...)" ;;
    esac
  done
else
  # Key Vault objects
  for o in $(printf '%s\n' "$BODY" | grep -oE 'VAULT-(APPROLE-SECRET-ID|TOKEN)(-[0-9]+)?' | sort -u || true); do
    case "$o" in
      *-"$N") ok "Key Vault object $o" ;;
      *) err "pulls the WRONG Key Vault object: $o (expected the -$N one)" ;;
    esac
  done
fi

# 4. DSM client id (certificate-manager OAUTH2_CLIENT_ID / federator+REST idp.client.id;
#    redis.idp.* and OTEL_* use the internal dpn-service-client and are excluded)
CLIENTS=$(printf '%s\n' "$BODY" \
  | sed -nE 's/^[[:space:]]*OAUTH2_CLIENT_ID:[[:space:]]*"?([^"[:space:]]+)"?.*/\1/p; s/^[[:space:]]*idp\.client\.id=([^[:space:]]+).*/\1/p' \
  | sort -u || true)
COUNT=$(printf '%s\n' "$CLIENTS" | grep -c . || true)
if [ "$COUNT" -ne 1 ]; then
  err "expected exactly one DSM client id, found $COUNT: $(echo $CLIENTS)"
elif [ -n "$EXP_CLIENT" ] && [ "$CLIENTS" != "$EXP_CLIENT" ]; then
  err "DSM client id $CLIENTS does not match $EXP_CLIENT (dpn-certificate-manager-$N)"
else
  ok "DSM client id $CLIENTS${EXP_CLIENT:+ (matches dpn-certificate-manager-$N)}"
fi

# 5. AppRole role id (certificate-manager VAULT_APPROLE_ROLE_ID / federator+REST VAULT_ROLE_ID)
ROLES=$( { printf '%s\n' "$BODY" | sed -nE 's/^[[:space:]]*VAULT_APPROLE_ROLE_ID:[[:space:]]*"?([^"[:space:]]+)"?.*/\1/p'
           printf '%s\n' "$BODY" | grep -A1 -E '^[[:space:]]*- name: VAULT_ROLE_ID$' | sed -nE 's/^[[:space:]]*value:[[:space:]]*"?([^"[:space:]]+)"?.*/\1/p'; } \
  | sort -u || true)
COUNT=$(printf '%s\n' "$ROLES" | grep -c . || true)
if [ "$COUNT" -ne 1 ]; then
  err "expected exactly one AppRole role id, found $COUNT: $(echo $ROLES)"
elif [ -n "$EXP_ROLE" ] && [ "$ROLES" != "$EXP_ROLE" ]; then
  err "AppRole role id $ROLES does not match $EXP_ROLE (the role id of dpn-vault-https-$N)"
else
  ok "AppRole role id $ROLES${EXP_ROLE:+ (matches dpn-vault-https-$N)}"
fi

if [ "$FAIL" -ne 0 ]; then
  echo "::error::[$LABEL $N] wiring check FAILED - instance $N must use only dpn-vault-https-$N and its own credentials."
  exit 1
fi
echo "[$LABEL $N] wiring check passed - wired only to dpn-vault-https-$N."
