# Changelog 

**Repository:** `dpn-federator-certificate-manager`  
**Description:** `Tracks all notable changes, version history, and roadmap toward 1.0.0 following Semantic Versioning.`  

---

All notable changes to this repository will be documented in this file.

This project follows **Semantic Versioning (SemVer)** ([semver.org](https://semver.org/)), using the format:

`[MAJOR].[MINOR].[PATCH]`
- **MAJOR** (`X.0.0`) – Incompatible API/feature changes that break backward compatibility.
- **MINOR** (`0.X.0`) – Backward-compatible new features, enhancements, or functionality changes.
- **PATCH** (`0.0.X`) – Backward-compatible bug fixes, security updates, or minor corrections.
- **Pre-release versions** – Use suffixes such as `-alpha`, `-beta`, `-rc.1` (e.g., `2.1.0-beta.1`).
- **Build metadata** – If needed, use `+build` (e.g., `2.1.0+20260314`).

---

## How to Update This Changelog

1. When making changes, update this file under the **Unreleased** section.
2. Before a new release, move changes from **Unreleased** to a new dated section with a version number.
3. Follow **Semantic Versioning** rules to categorise changes correctly.
4. If pre-release versions are used, clearly mark them as `-alpha`, `-beta`, or `-rc.X`.

---
## Release 2.1.2 - December 2026

### Added
- None

### Fixed
- Updated version of java runtime container to use java version 21.0.13.1 to fix Java4Shell (CVE-2026-114938) a memory-corruption vulnerability in OpenJDK's Base64 decoder 

### Removed
- None



## Release 2.1.1 - November 2026

### Added

- Shared DPN: 
- - Updates to the management of digital certificates securing federation, required for shared DPN on Azure
- - Added separate N-instance pipelines for the vault and certificate manager
- - Renamed shared Vaults to dpn-vault-https-0N and added a vault wiring check
- - Added dev and test overlays for shared DPN instances 02 and 03

### Fixed

- AWS: Config file hot fix for the Certificate Manager and Vault AWS deployment - updated the AWS GitHub workflows, value files and the TLS, bootstrap-bundle and vault-init scripts used by the AWS pipelines

### Removed

- None

## Release 2.1.0 - October 2026

### Added

- Certificate Manager to OTEL HTTPS connection with OAUTH using DPN Keycloak.

### Fixed

- None

### Removed

- None

## Release 2.0.0 - September 2026

### Added

- DPN Vault authentication using App Role
- Use of container temp location for keystore and truststore file instead of shared file storage
- OTEL connection using HTTPS configuration
- AWS deployment pipeline using Github Actions

### Fixed

- Security vulnerabilities from Release 1.0.0

### Removed

- DPN Vault authentication using root token
- Shared file storage for keystore and truststore


## Release 1.0.0 - July 2026


- Automated DPN certificate renewal from DSM
- Signed certificate generation from DSM provided bootstrap package
- Mutual TLS authentication using signed certificate between DPN and DSM
- Storage of certificates in Hashicorp Vault
- SMB Based file share for storing keystore and truststore certificate files
- Private JWT Assertion Authentication between DPN and DSM
- Centralized logging to Open telemetry platform

---

## Maintained by the National Energy System Operator (NESO)

Copyright 2026 NESO and the Crown.  This work is licensed under the Open Government Licence 3.0 (OGL). This work has been developed by NESO using content licensed by the Department for Business and Trade (UK) under the OGL.   
 
Licensed under the Open Government Licence v3.0.

For full licensing terms, [OGL_LICENSE.md](./OGL_LICENSE.md)