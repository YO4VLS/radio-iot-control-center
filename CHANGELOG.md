# Changelog / Istoric modificări

This is the live changelog; archived version notes and files are unchanged.

## [Unreleased]
- Development infrastructure: shared AGENTS.md and CLAUDE.md, review process, repository/archive integrity checks, Gradle host test integration and versioned CI APK artifacts with SHA-256 and source provenance. No application behavior or version number changed.
- Owner-approved permanent RSA-4096 signing key generated and stored as encrypted environment secrets in GitHub preview-signing, restricted to main. Historical v0.22 certificate retained separately. Future signed APKs use the permanent certificate; initial migration from old APK requires backup and reinstall. Signed releases remain manual and gated by all application checks.
- Existing SDR background emulator regression (v0.22) remains open. See BACKLOG-v0.22.md. Do not mark as fixed on the basis of CI setup.

## [0.22.0] — 2026-12-21 (build 23)
- Persistent editable device profile (name/type/URL/location/favorite), migration from v0.21, MAC conflict guard and RoLink/SVXLink recognition improvements.
- Historical tests and limitations: TEST-RESULTS-v0.22.txt and BACKLOG-v0.22.md.
- All available release archives v0.1–v0.22, including v0.7.1 and separate variants, synchronized to GitHub. Some early source snapshots are unavailable; original historical APKs are unchanged.

## Earlier versions
See README.md, root BACKLOG-v0.18.md through BACKLOG-v0.21.md, TEST-RESULTS-v*.txt and versions/README.md. Historical work is retained rather than reconstructed.
