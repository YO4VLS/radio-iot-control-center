# Radio & IoT Control Center — shared agent instructions

These rules apply to the entire repository, including Claude Code, ChatGPT/Codex and other contributors.

## Before doing work
- Start from the current main branch: fetch, inspect git status/log and avoid overwriting another contributor's work. Use a separate branch/worktree per task; do not force-push, rewrite history or merge unreviewed changes.
- Read README.md, README.ro.md, app/build.gradle.kts, CHANGELOG.md and the current BACKLOG-v*.md (derive the version from Gradle; for 0.22.0 it is BACKLOG-v0.22.md). Consult the corresponding TEST-RESULTS file and docs/DEVELOPMENT.md.
- For specific hardware/protocol tasks inspect the actual modules and their tests. Use primary manuals, standards, upstream code and community reports; distinguish verified facts from assumptions. Don't read APKs, ZIPs or vendored sources unless needed.

## Implementation
- Preserve the existing native Kotlin Android application, adaptive phone/DeX UI, data, settings, package identity and all existing features unless the owner explicitly requests removal. Keep AI Local excluded as requested.
- Work incrementally; don't rewrite the app to solve one feature. Keep source, tests and docs in the same change. Ask before irreversible changes, new sensitive permissions, credential handling, radio TX or destructive firmware/storage actions.
- Support Android 8+ (min SDK 26), the configured SDK/API, JDK 17, Gradle 8.9, Kotlin/AGP versions in build files and documented native ABIs. Preserve third-party license notices/source.
- Use only authorized local networks/devices; never guess credentials or control equipment automatically. Maintain clear opt-in confirmation for TX, writes/flash, Home Assistant actions and MQTT commands. Do not treat scans, simulated results or protocol guesses as identification or hardware validation.
- Never commit secrets, signing material, private IP/MAC/callsign-location combinations or real device inventories. Anonymize fixtures and logs. A public test certificate fingerprint is not a private key.
- Preserve all historical APKs, ZIPs, archived lists and the corresponding SHA-256 manifest. Add new version artifacts only after explicit release request; never relabel an old APK as new.

## Verification and delivery
- For every source/configuration change, update CHANGELOG.md (Unreleased or new version) and the current root backlog with the actual change, outstanding work and test evidence. Keep unfinished requirements, do not mark a feature complete merely because UI exists or code compiles. Historical versions in versions/ are immutable.
- Run the deterministic checks in docs/DEVELOPMENT.md. Use actual host JVM tests and emulator smoke tests. Do not weaken tests, suppress failures or claim physical-device validation without performing it. The archived reports are historical evidence only.
- On requested release increment versionCode and versionName, carry forward the complete backlog, update both READMEs and the changelog. Do not bump version for each small non-release task. Keep CI artifacts distinguishable by version/build/commit.
- CI test APKs use a temporary debug certificate. For future signed updates of ro.radioiot.control.preview12, pin and verify the permanent release certificate in docs/preview-signing-cert.sha256. The legacy v0.22 certificate is preserved separately; the first install with the new permanent key requires migration/reinstallation after a backup, with explicit owner consent. Never disclose or replace the permanent key without the owner's approval.
- Use the existing GitHub Actions workflow for builds. A failed or skipped test is not a pass. Report links to the PR/commit, verification logs, APK artifact and exact certificate/compatibility limitations. Do not claim a downloadable APK exists before verifying it.
- Respond in Romanian; summarize changed files, actual verification, remaining limitations and decisions requiring the owner.

See docs/DEVELOPMENT.md for commands, CI, signing and version archive policy.
