#!/usr/bin/env sh
# =============================================================================
# create-vault-tls-bootstrap.sh  —  DPN Platform (Vault TLS PART 1 helper)
#
# Generates the Vault server TLS material + certificate-manager truststore, in
# the DSI manual-doc working-directory layout so the whole set can be archived:
#
#   $OUT_DIR/
#     ca/
#       rootCA.key            self-signed Root CA private key  (CN=dpn-vault-root)
#       rootCA.crt            self-signed Root CA certificate
#     certs/
#       vault-openssl.cnf     openssl config (subject + SANs)
#       vault.key             Vault server private key
#       vault.csr             Vault server CSR
#       vault.crt             Vault server certificate (signed by the Root CA)
#     truststore.jks          PKCS12 truststore containing the Root CA
#
# The calling workflow publishes:
#   certs/vault.crt / certs/vault.key / truststore-password -> Key Vault
#   truststore.jks -> cert-manager-truststore K8s secret
#   the whole $OUT_DIR -> a pipeline artifact
#
# WARNING: ca/rootCA.key and certs/vault.key are PRIVATE KEYS. Whoever calls
# this must protect the output directory / artifact accordingly.
#
# Inputs (environment):
#   COUNTRY          Subject C   (e.g. GB)          [required]
#   ORG              Subject O   (e.g. DSI)         [required]
#   TRUSTSTORE_PASS  truststore password            [required]
#   OUT_DIR          output directory               [required]
#   SAN_NAMESPACE    k8s namespace in the cert SAN  [default: ns-dpn-01]
#   EXTRA_SANS       extra comma-separated DNS SANs [optional] e.g. vault.your-org.com
# =============================================================================
set -eu

: "${COUNTRY:?COUNTRY is required}"
: "${ORG:?ORG is required}"
: "${TRUSTSTORE_PASS:?TRUSTSTORE_PASS is required}"
: "${OUT_DIR:?OUT_DIR is required}"
SAN_NAMESPACE="${SAN_NAMESPACE:-ns-dpn-01}"

CA_DIR="$OUT_DIR/ca"
CERTS_DIR="$OUT_DIR/certs"
mkdir -p "$CA_DIR" "$CERTS_DIR"

SVC_FQDN="vault-https.${SAN_NAMESPACE}.svc.cluster.local"

echo "=========================================="
echo " Generating Vault TLS material"
echo "   C=$COUNTRY  O=$ORG"
echo "   SAN (primary): $SVC_FQDN"
echo "   OUT_DIR: $OUT_DIR"
echo "=========================================="

# ---------------------------------------------------------------------------
# 1) Root CA  (CN=dpn-vault-root)  ->  ca/
# ---------------------------------------------------------------------------
openssl genrsa -out "$CA_DIR/rootCA.key" 4096
openssl req -x509 -new -nodes -sha256 -days 3650 \
  -key "$CA_DIR/rootCA.key" \
  -subj "/C=$COUNTRY/O=$ORG/CN=dpn-vault-root" \
  -out "$CA_DIR/rootCA.crt"

# ---------------------------------------------------------------------------
# 2) openssl config with subject + SANs  ->  certs/vault-openssl.cnf
#    The internal k8s DNS name is always included; EXTRA_SANS are appended.
# ---------------------------------------------------------------------------
CNF="$CERTS_DIR/vault-openssl.cnf"
{
  echo "[ req ]"
  echo "default_bits       = 4096"
  echo "prompt             = no"
  echo "default_md         = sha256"
  echo "req_extensions     = req_ext"
  echo "distinguished_name = dn"
  echo ""
  echo "[ dn ]"
  echo "C  = $COUNTRY"
  echo "O  = $ORG"
  echo "CN = vault"
  echo ""
  echo "[ req_ext ]"
  echo "subjectAltName = @alt_names"
  echo ""
  echo "[ alt_names ]"
  echo "DNS.1 = $SVC_FQDN"
  echo "DNS.2 = vault-https"
  echo "DNS.3 = vault-https.${SAN_NAMESPACE}"
  echo "DNS.4 = vault-https.${SAN_NAMESPACE}.svc"
  echo "DNS.5 = localhost"
  echo "IP.1  = 127.0.0.1"

  n=5
  OLD_IFS="$IFS"; IFS=','
  for san in ${EXTRA_SANS:-}; do
    san="$(printf '%s' "$san" | tr -d '[:space:]')"
    [ -z "$san" ] && continue
    n=$((n + 1))
    echo "DNS.$n = $san"
  done
  IFS="$OLD_IFS"
} > "$CNF"

# ---------------------------------------------------------------------------
# 3) Vault leaf key + CSR + signed cert  ->  certs/
# ---------------------------------------------------------------------------
openssl genrsa -out "$CERTS_DIR/vault.key" 4096
openssl req -new \
  -key "$CERTS_DIR/vault.key" \
  -out "$CERTS_DIR/vault.csr" \
  -config "$CNF"

openssl x509 -req -sha256 -days 825 \
  -in "$CERTS_DIR/vault.csr" \
  -CA "$CA_DIR/rootCA.crt" \
  -CAkey "$CA_DIR/rootCA.key" \
  -CAcreateserial \
  -extensions req_ext \
  -extfile "$CNF" \
  -out "$CERTS_DIR/vault.crt"

# The CA serial file is an intermediate, not part of the archived set.
rm -f "$CA_DIR/rootCA.srl"

# ---------------------------------------------------------------------------
# 4) PKCS12 truststore (Root CA as trust anchor)  ->  truststore.jks
#    Prefer keytool (canonical); fall back to openssl if no JRE on the runner.
# ---------------------------------------------------------------------------
TRUSTSTORE="$OUT_DIR/truststore.jks"
rm -f "$TRUSTSTORE"

# keytool is REQUIRED. Do NOT fall back to `openssl pkcs12 -export -nokeys`:
# Java does not recognise the certs in such a store as trust anchors, so
# cert-manager fails with:
#   InvalidAlgorithmParameterException: the trustAnchors parameter must be non-empty
if ! command -v keytool >/dev/null 2>&1; then
  echo "ERROR: keytool not found. It is required to build a Java-compatible" >&2
  echo "truststore (openssl PKCS12 stores are read by Java as having no trust" >&2
  echo "anchors). Install a JRE or use actions/setup-java before this script." >&2
  exit 1
fi

keytool -import -trustcacerts -noprompt \
  -alias ca \
  -file "$CA_DIR/rootCA.crt" \
  -keystore "$TRUSTSTORE" \
  -storetype PKCS12 \
  -storepass "$TRUSTSTORE_PASS"

echo "=========================================="
echo " Done. Layout:"
echo "   $CA_DIR/rootCA.key"
echo "   $CA_DIR/rootCA.crt"
echo "   $CERTS_DIR/vault-openssl.cnf"
echo "   $CERTS_DIR/vault.key"
echo "   $CERTS_DIR/vault.csr"
echo "   $CERTS_DIR/vault.crt"
echo "   $TRUSTSTORE"
echo "=========================================="
