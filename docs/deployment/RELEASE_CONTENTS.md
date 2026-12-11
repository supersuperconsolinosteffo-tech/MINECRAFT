# Release contents and verification evidence

## Provenance

- Repository: `https://github.com/supersuperconsolinosteffo-tech/MINECRAFT`
- Validated source commit: `9ef636266a96348fc7fc6b7051fb6dbee2df5bec`
- Successful CI run for that exact commit: [48889570420](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/48889570420)
- Actions artifact name: `MaceRoulette-9ef636266a96348fc7fc6b7051fb6dbee2df5bec`
- Artifact ID from Actions API: `16576700832`
- Outer Actions archive metadata size: 1,884,624 bytes
- GitHub Actions archive digest: `sha256:a2e767972c86ac9e80e4555fd98e75ce2be417e8f3fcebdcc980adc856137031` (**outer Actions artifact archive, not inner release ZIP**)

## `/mr join` candidate CI (not a release)

- Candidate source commit: `6c17da31546c01712595ee984486e6b35e27c322`
- CI run: [48900118839](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/48900118839) — **failure**.
- Java 21 Paper reproducible build and Java 25 Velocity build: passed. Full server-independent suite: 446 passed, 0 failed.
- `Validate isolated Minecraft integration harness`: failed because its role-separation test expects a Velocity admission-confirmation message that the checked-in Velocity source does not contain. Runtime acquisition and real live acceptance did not run.
- Actions artifact: `MaceRoulette-6c17da31546c01712595ee984486e6b35e27c322`, ID `16582013995`. Outer Actions archive metadata digest: `sha256:a5c058dd869bf523b4e9148a9b0c6d279c806456a429d947a12454239ded13cf` (outer archive only).
- CI build annotations reported these pre-acceptance build outputs (hashes are not independently verified against downloaded bytes):

| Candidate-run file | Bytes | CI-reported SHA-256 |
|---|---:|---|
| `MaceRoulette-Network-1.3.0.zip` (inner bundle ZIP) | 731,188 | `85ef8deb5763bfa3238a08c7d40f60206595a7d14a60aef3bd0df2a20c30fa48` |
| `MaceRoulette-Frontend-1.2.5.jar` | 350,091 | `16c46f0ca19dff95f7e0714a4f10a137880951a3cc8d9d364478a2236c7e9a37` |
| `MaceRoulette-Backend-1.2.5.jar` | 350,091 | `d56dab9af4aadd19892bbe5799cb972933e919e98a5b2a998f6404952a6a4486` |
| `MaceRoulette-Velocity-1.3.0.jar` | 46,945 | `ba746242e983c52ceba6d561bd874ab070ea044de94ffb9302a92596f24c4f30` |
| `MaceRoulette-1.2.5.jar` (standalone Paper JAR) | 350,090 | `1aa8b0e6225ff3a152cf900a12fee57e7d6bd8bbbaa543d65cc20ff31949f391` |

The ZIP digest above is the inner package SHA-256. It is distinct from the Actions outer archive metadata digest `sha256:a5c058dd869bf523b4e9148a9b0c6d279c806456a429d947a12454239ded13cf`.

The artifact contains a pre-acceptance build output only. It is not a newly validated release and must not be installed. No 1.3.1 release was built. This candidate run does not supersede or alter the old 1.3.0 evidence listed above.

## Critical independent-verification limitation

The authenticated GitHub CLI `gh run download` for the exact run/artifact redirected to signed `productionresultssa7.blob.core.windows.net` storage and failed with `EOF`. Fetching the run logs with `gh run view --log` also failed with `EOF` at `results-receiver.actions.githubusercontent.com`. The metadata API still reports the artifact unexpired; the signed payload/log hosts are outside this workspace's permitted outbound-host list. No artifact ZIP was extracted or inspected. Therefore **the package inventory, member byte sizes, embedded release ZIP size, and member SHA-256 values have not been independently verified here**. Do not present the CI-reported inner package digest or role-JAR hashes below as locally verified checksums. CI reports reproducible builds, a release manifest, artifact upload/download and round-trip verification; that remains CI evidence, not a substitute for a direct package inspection.

The expected inner release package digest recorded from the earlier successful CI report is `sha256:f931e32596b95a22eff284b5f1e58216bbfca59a92f86772b0ded238ef9a0a89`; expected size 723,481 bytes. **Reported by CI, not independently checked against the actual ZIP here.**

## CI-reported package inventory — awaiting owner ZIP inspection

The source packaging script `tools/package_network_bundle.py` assembles a versioned bundle intended to contain:

| Intended member/path (from packaging source) | CI-reported evidence | Role/purpose | Local archive check |
|---|---|---|---|
| `Paper/Hub-MaceRoulette-Frontend-1.2.5.jar` | SHA-256 `60c54f16828f46b04636e77068712aa97a4225a4636e5169a84ae55196704a5d` | Paper plugin frontend role: Citizens NPC entry and network request | **Not verified: artifact unavailable** |
| `Paper/Dedicated-MaceRoulette-Backend-1.2.5.jar` | SHA-256 `cb3718f090916edb4dc4ec8344dc447a75374c80ef2488e81db203ee98783c3d` | Paper plugin backend role: authoritative network/match services | **Not verified: artifact unavailable** |
| `Velocity/MaceRoulette-Velocity-1.3.0.jar` | SHA-256 `ba746242e983c52ceba6d561bd874ab070ea044de94ffb9302a92596f24c4f30` | Velocity control bridge/route integration | **Not verified: artifact unavailable** |
| `config/paper.yml` | No independent member hash/size | Shared/standalone Paper config template | **Not verified: artifact unavailable** |
| `config/paper-frontend.yml` | No independent member hash/size | Paper frontend role config template | **Not verified: artifact unavailable** |
| `config/paper-backend.yml` | No independent member hash/size | Paper backend role config template | **Not verified: artifact unavailable** |
| `config/velocity.properties` | No independent member hash/size | Velocity role config template | **Not verified: artifact unavailable** |
| `INSTALL.md` | No independent member hash/size | Bundled network install/operator notes | **Not verified: artifact unavailable** |
| `tools/install_network_bundle.py` | No independent member hash/size | Offline local explicit-path installer/rollback helper; not Pterodactyl automation | **Not verified: artifact unavailable** |
| `SHA256SUMS` | Manifest generated by package source | Per-member SHA-256 manifest | **Not verified: artifact unavailable** |

Hashes above were previously emitted by the successful CI build annotation. They are included to identify what to compare after obtaining the exact artifact, not as a license to install an unrelated local JAR. Member names and package presence must be confirmed against actual archive listing/manifest before use.

The package contains role plugins, not Paper/Velocity server runtimes or Citizens. Install those separately using the versions owner-approved against the validated staging versions. The staging dependency versions were Paper 1.21.4 build 232, Velocity 4.3.1 build 45, Citizens 2.0.37 build 3714. No upstream-published SHA verification was independently available for the Citizens build in CI; obtain it from the publisher if required by owner policy.

## Source-level verification

Source inspected at the validated baseline includes:

- `tools/package_network_bundle.py` (bundle inputs and naming)
- `tools/install_network_bundle.py` (explicit paths, role/dependency/checksum preflight, backups/rollback and stop-server acknowledgement; it is a local helper, not Pterodactyl automation)
- Paper plugin role startup, `plugin.yml`, `config.yml`, `BackendSettings`, `FrontendSettings`
- `velocity-plugin` settings parser/defaults and `config.properties`
- `docs/network/INSTALL_NETWORK.md`

Source proves implementation intent/configuration, not the byte contents of an inaccessible artifact. The current worktree also contains a candidate `/mr join` implementation that is not in this baseline package and has not been validated. If it passes the full workflow and live acceptance, generate a new artifact from that exact new commit and verify it separately; do not overwrite, rename, or silently substitute the existing 1.3.0 artifact.

### Installer helper safety and scope (source inspection only)

`tools/install_network_bundle.py` is a local/offline tool: it has no panel API, SSH, HTTP, or Minecraft-process integration. It requires explicit existing Hub/backend/Velocity directories, a trusted externally supplied 64-hex bundle digest, explicit `--servers-stopped`, Java 21 and Java 25 executables, writable roots, and an external backup directory. It rejects unsafe/duplicate archive paths, verifies the ZIP digest and exact `SHA256SUMS` coverage/member hashes, checks required role filenames/config templates/installer docs, checks existing Paper role config and Citizens presence, and has a dry-run preflight. It does **not** inspect Pterodactyl configuration, install Paper/Velocity/Citizens, create secure forwarding, configure ACLs, or set secrets.

On install it backs up existing `MaceRoulette*.jar` files under each supplied `plugins/` directory and the corresponding Mace Roulette role config, then replaces matching plugin JARs; it writes a default role config only if that file is absent. It does not back up whole server roots, Paper worlds, Citizens, `velocity.toml`, panel settings, allocations, firewall rules, or external secret values. Rollback restores backed-up matching JARs and removes a newly installed config only when its bytes are unchanged; existing configs are not overwritten by install. The owner must still use a full Pterodactyl/provider backup for production changes. Do not treat this helper's backup as a server restore point or mistake it for a Pterodactyl installer.

## Owner verification procedure

1. In GitHub Actions, open successful run `48889570420` for commit `9ef636266a96348fc7fc6b7051fb6dbee2df5bec`; download its artifact named above. Confirm artifact provenance and do not use a “latest” artifact from another run.
2. Inspect outer archive contents. Extract the nested `dist/MaceRoulette-Network-1.3.0.zip` to a clean directory.
3. Compute SHA-256 of the nested ZIP and compare to the CI-reported expected hash above. A mismatch is a hard stop. Run `unzip -t` and list archive members (`unzip -l`).
4. Compare every listed member against the CI build manifest and this table. Compute per-JAR SHA-256 and compare to the role values above. Record actual member sizes and hashes privately as the evidence table currently lacks independently verified member sizes.
5. Review templates/configs for placeholders only. Confirm no environment secrets, private owner endpoints, staging tokens, test-only forwarding settings, or actual server-specific values have been introduced. Do not treat a clean source template as proof of the built archive contents.
6. If bytes, manifest, names, hashes, or unexpected secret/private values disagree, do not install. Preserve the artifact and report the discrepancy.

Until that gate is done, the handoff makes **no independent claim** about the exact ZIP's full contents, file sizes, template contents, embedded scripts, or secret-free status.
