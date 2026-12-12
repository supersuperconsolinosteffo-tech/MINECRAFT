# Release contents and verification

## Current release line: Mace Roulette Network 1.3.1

Install only the `MaceRoulette-Network-1.3.1.zip` uploaded by a successful `Java 21 build and tests` workflow run for the exact commit recorded inside `RELEASE-MANIFEST.json`. The workflow will only upload that release artifact after Java compilation, the full server-independent suite, integration-harness tests, installer tests, real disposable Paper/Citizens/Velocity/Mineflayer acceptance, package inspection, and the artifact round-trip all pass. The machine-readable manifest in the bundle is the source of truth for the accepted source commit, runtime lock, role JAR sizes/hashes, and live-acceptance assertions.

The downloadable Actions artifact is an outer archive containing the built ZIP, role JARs, checksums, runtime lock, release manifest, machine-readable live evidence, and logs. Do not confuse the Actions outer archive digest with the SHA-256 of `MaceRoulette-Network-1.3.1.zip`. The ZIP's internal `SHA256SUMS` covers every other ZIP member; `dist/SHA256SUMS` covers the bundle ZIP and role JARs. The workflow also checks exact file inventory, ZIP integrity, member sizes and SHA-256 values, tested-JAR byte identity, release/runtime-manifest consistency, and secret/test-marker-free text contents before upload.

### Required bundle members

- `Paper/Hub-MaceRoulette-Frontend-1.2.5.jar`
- `Paper/Dedicated-MaceRoulette-Backend-1.2.5.jar`
- `Velocity/MaceRoulette-Velocity-1.3.1.jar`
- `config/paper.yml`, `config/paper-frontend.yml`, `config/paper-backend.yml`
- `config/velocity.properties`
- `tools/install_network_bundle.py`
- `INSTALL.md`
- `runtime-lock.json` — pinned Paper, Velocity, and Citizens acceptance runtime provenance; server binaries themselves are not bundled.
- `RELEASE-MANIFEST.json` — exact source SHA, toolchain/dependency information, role-JAR hashes, and all-PASS acceptance assertions.
- `SHA256SUMS` — exact per-member SHA-256 coverage for the bundle.

The plugin ZIP is not a Paper/Velocity server installation. Pterodactyl still needs separately installed Paper 1.21.4, Velocity 4.3.1, and Citizens on the frontend. The CI acceptance target pins Paper 1.21.4 build 232 / Java 21, Velocity 4.3.1 build 45 / Java 25 runtime (Java 21 bytecode), Citizens 2.0.37 build 3714, and Mineflayer 4.39.0 / Node.js 22. Check the embedded runtime lock for the exact upstream URLs, build identifiers, and SHA-256 values used by the accepted run.

### Download and verify

1. Open the successful workflow run for the exact source SHA shown in `RELEASE-MANIFEST.json`; download its `MaceRoulette-<source-sha>` Actions artifact, not an artifact from another run.
2. Record the outer Actions archive digest and size from GitHub artifact metadata separately. Extract the outer archive and locate `dist/MaceRoulette-Network-1.3.1.zip`.
3. Compare the nested ZIP SHA-256 with `dist/SHA256SUMS` from the same artifact. Run `unzip -t` and list the members.
4. Verify `SHA256SUMS` inside the nested ZIP exactly covers the other members; recompute each member's size and SHA-256, especially all three role JARs. Confirm the release manifest source SHA and acceptance verdict match the workflow run.
5. Review the role templates and documentation for owner placeholders. Supply only owner-approved production endpoints and secret values through protected process environment variables, never the ZIP or Git.

The CI workflow performs these checks against the actual package bytes before upload and then downloads the Actions artifact back to the runner to compare the ZIP byte-for-byte with the inspected package. Its machine-readable `package-inventory.json`, `runtime-lock.json`, live `evidence.json`, and logs are uploaded as a separate CI evidence artifact even when a gate fails. A failed run's candidate outputs are not releases.

## Historical 1.3.0 baseline and earlier candidate failure

The previous validated baseline was `9ef636266a96348fc7fc6b7051fb6dbee2df5bec` (CI run [48889570420](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/48889570420)). That baseline validated the Citizens NPC route but did not attach a frontend `/mr join` handler. Its old 1.3.0 Actions artifact remains separate and must not be replaced or represented as containing the command.

The first command candidate, `6c17da31546c01712595ee984486e6b35e27c322`, failed CI run [48900118839](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/48900118839) before live acceptance: Velocity did not send player-facing feedback when backend arrival admission was rejected or could not be confirmed, and the timeout prompted an NPC-only retry. The 1.3.1 source correction adds the missing Velocity feedback and a regression check for rejection/timeout cleanup and lobby-return ordering. Only the subsequent exact-source all-green workflow run and its 1.3.1 package are eligible for owner-side installation.

The prior baseline artifact metadata identified Actions artifact `16576700832` (outer archive 1,884,624 bytes; metadata digest `sha256:a2e767972c86ac9e80e4555fd98e75ce2be417e8f3fcebdcc980adc856137031`). CI had reported an inner 1.3.0 ZIP of 723,481 bytes with SHA-256 `f931e32596b95a22eff284b5f1e58216bbfca59a92f86772b0ded238ef9a0a89`; reported role hashes were frontend `60c54f16828f46b04636e77068712aa97a4225a4636e5169a84ae55196704a5d`, backend `cb3718f090916edb4dc4ec8344dc447a75374c80ef2488e81db203ee98783c3d`, and Velocity `ba746242e983c52ceba6d561bd874ab070ea044de94ffb9302a92596f24c4f30`. These are CI-reported values only: the old outer archive could not be downloaded in this workspace, so no old ZIP member bytes or JAR hashes were independently verified.

The failed `6c17da3` candidate run uploaded Actions artifact `16582013995` (outer archive 1,779,228 bytes; metadata digest `sha256:a5c058dd869bf523b4e9148a9b0c6d279c806456a429d947a12454239ded13cf`). Its build annotation reported the pre-acceptance inner 1.3.0 ZIP as 731,188 bytes, SHA-256 `85ef8deb5763bfa3238a08c7d40f60206595a7d14a60aef3bd0df2a20c30fa48`; candidate-run JAR hashes were frontend `16c46f0ca19dff95f7e0714a4f10a137880951a3cc8d9d364478a2236c7e9a37`, backend `d56dab9af4aadd19892bbe5799cb972933e919e98a5b2a998f6404952a6a4486`, and Velocity `ba746242e983c52ceba6d561bd874ab070ea044de94ffb9302a92596f24c4f30`. Those are distinct artifact/run values and are also not independent package inspections; the failed candidate ZIP is not a release.

## Operational scope and safety

`tools/install_network_bundle.py` is a local/offline helper, not a Pterodactyl integration. It requires explicit server directories, a trusted external ZIP SHA-256, Java 21 and Java 25 paths, and an explicit `--servers-stopped` acknowledgement. It checks bundle/member digests and the PASS release/runtime manifests, validates the role targets and Citizens presence, preserves existing role configuration, and supports rollback from a local backup. It does not install server runtimes or Citizens, configure the panel, create forwarding, set secrets, modify firewall/ACLs, or back up whole Paper worlds and provider settings. Use the Pterodactyl/provider backup and owner procedure documented in [setup](PTERODACTYL_SETUP.md) and [rollback](ROLLBACK_AND_TROUBLESHOOTING.md).

A CI staging pass is not production deployment or owner acceptance. The control channel uses authenticated HMAC but is not encrypted; restrict it to approved private routes and ACLs. Production Velocity/Paper player forwarding, provider networking, backups/restores, load limits, and operational recovery still require owner/provider review and testing. No production server, Pterodactyl panel, player service, or owner credential was accessed for this handoff.
