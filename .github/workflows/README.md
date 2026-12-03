# GitHub Actions CD (deployment)

These workflows are self-contained and runnable directly from this repo — `workflow_dispatch` from the Actions tab, no dependency on any other repo. (Separate from this repo's existing OSS release/CI workflows above — `maven.yml`, `docker-ghcr.yml`, etc.)

- `dpn-gha-certificate-manager-cd.yaml` — installs the Certificate Manager chart.
- `dpn-gha-vault-cd.yaml` — installs the basic (non-TLS) Vault chart.
- `dpn-gha-vault-https-cd.yaml` — installs the Vault-HTTPS chart, runs `scripts/vault-init.sh`.
- `dpn-gha-vault-tls-bootstrap-cd.yaml` — generates Vault's TLS material via `scripts/create-vault-tls-bootstrap.sh`.
- `dpn-gha-vault-load-bundle-cd.yaml` — loads the signed certificate bundle into Vault via `scripts/load-bootstrap-bundle.sh`.
- `dpn-gha-certificate-manager-role-id-creation.yaml` — provisions this component's own Vault AppRole identity. (Previously a shared workflow with `dpn-rest-federator-gateway` via a `component` input when both were dispatched centrally; now that each runs natively from its own repo, this copy only provisions `certificate-manager` — see that repo's own copy for `rest-federator`.)
- `dpn-gha-tls-cd.yml` — cross-cutting platform TLS bootstrap (Vault/Keycloak/Kafka/Federator Gateway/Health Monitoring), kept here as this repo is its closest owner.
- `dpn-gha-prerequisite-pipeline.yaml` — the newer, actively-developed replacement for `dpn-gha-tls-cd.yml` / `dpn-gha-vault-tls-bootstrap-cd.yaml` per source's own documentation; uses `scripts/create-dpn-tls.sh`.
- `dpn-gha-certificate-manager-rollback.yaml` / `dpn-gha-certificate-manager-uninstall.yaml` — per-release (`certificate-manager`, `vault-https`) or `all` (both, in reverse-dependency order), with a confirmation-text gate. Matches the scope of the real ADO `dpn-certificate-manager-rollback.yaml` / `certificate-manager-uninstall-cd.yaml` pipelines — the legacy plain-HTTP `vault` chart has no rollback/uninstall automation there either.

`scripts/vault-init.sh`, `create-vault-tls-bootstrap.sh`, `load-bootstrap-bundle.sh`, `create-dpn-tls.sh` were copied in from `dpn-containerised-deployment-service`'s component-local script set (a materially different, newer implementation than the similarly-named scripts previously reverse-fed as shared `config/scripts/*` reference copies) — these are the ones the actual CD workflows above read. `vault/setup-approle.sh` and `vault/certificate-manager-policy.hcl` were already present in this repo.

## Shared DPN workflows (instances 02..N)

Ports of the ADO `shared-dpn` pipelines. Each takes `totalDpnCount` (includes the primary), only touches instances 02..N and never the primary release. Instance `0N` needs overlays `charts/{certificate-manager,vault-https}/values/aws/<env>-<cluster>-0N.yaml`.

Run in this order:

1. `dpn-gha-shared-vault-https-cd.yaml` — deploys `dpn-vault-https-0N`; with `runVaultInit` stores `vault-https-0N/VAULT_TOKEN` in Secrets Manager and syncs it to `certificate-manager-0N/VAULT_TOKEN`.
2. `dpn-gha-shared-vault-load-bundle-cd.yaml` — loads each instance's signed bundle (environment secrets `BOOTSTRAP_KEY_0N`, `CERTIFICATE_PEM_0N`, `CA_CHAIN_PEM_0N`; up to instance 20).
3. `dpn-gha-shared-certificate-manager-role-id-creation.yaml` — creates the AppRole per instance and stores its secret-id/role-id under `dpn/<env>-<cluster>/certificate-manager-0N/`. Paste each role-id into the `-0N` overlay.
4. `dpn-gha-shared-certificate-manager-cd.yaml` — deploys `dpn-certificate-manager-0N`; fails before deploying if any overlay is missing, still has a `<PLACEHOLDER-...>`, or fails the wiring check (`.github/config/scripts/shared-dpn-wiring-check.sh`).
5. `dpn-gha-shared-certificate-manager-rollback.yaml` / `dpn-gha-shared-certificate-manager-uninstall.yaml` — cert-manager instances only; `confirm` must equal `totalDpnCount`.

## One-time setup required (not a workflow change)

- **GitHub Environments** named `<environment>-<cluster>` for each target (e.g. `dev-dpn01`, `test-dpn02`).
- **Repository or Environment secrets**: `AZURE_CLIENT_ID`, `AZURE_TENANT_ID`; `DPN_TLS_KEYSTORE_PASSWORD`, `DPN_TLS_TRUSTSTORE_PASSWORD`, `DPN_TLS_CLIENT_P12_PASSWORD` (for the TLS workflows).
- **AWS path**: relies on OIDC role-chaining into the shared hub role, then your account's `oidc_github_runner_admin` role — no AWS secret needed, but that role/trust must exist.
- **Self-hosted runner**: targets `runs-on: [self-hosted, vmss]` — register a runner with that label, or change `runs-on` to a pool you control.
- **Per-environment config**: `.github/config/{aws,azure}/<environment>-<cluster>.json` already has real target values — update if pointing at different infrastructure.

Nothing in the workflow logic itself needs editing to run these.
