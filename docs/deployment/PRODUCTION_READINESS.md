# Production readiness — limitations and evidence

## Status

**Not production-deployed, not Pterodactyl-installed, and not production-accepted.** No production server, panel, provider, credentials, or live player service was accessed for this handoff. The owner/operator must make and document all production decisions.

The earlier baseline commit `9ef636266a96348fc7fc6b7051fb6dbee2df5bec` passed CI run [48889570420](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/48889570420), which reported 446 server-independent assertions and disposable Paper/Citizens/Velocity/Mineflayer acceptance for the NPC path. The current `/mr join` candidate commit `6c17da31546c01712595ee984486e6b35e27c322` passed reproducible Java builds and all 446 server-independent assertions, but its full CI run [48900118839](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/48900118839) failed the isolated integration-harness test before runtime acquisition/live acceptance. Thus no live evidence exists for `/mr join`, and the candidate is not releasable. Earlier baseline staging evidence does not validate this changed source. Neither CI run demonstrates deployment to Pterodactyl, owner networks, production forwarding/authentication, backups/restores, real users, or owner acceptance.

## Release blockers / owner decisions

### 1. `/mr join` is missing from the validated artifact

Baseline `9ef636266a96348fc7fc6b7051fb6dbee2df5bec` declares `/mr` in `plugin.yml` but only attaches its gameplay executor in standalone mode. The current worktree contains a candidate frontend handler that reuses the NPC authenticated admission path and backend authority, but that change is not compiled, CI-tested, or live-accepted, and it is absent from the 1.3.0 artifact. If command fallback is mandatory, do not install the old package or claim the candidate is supported. A new commit and fresh successful CI/live acceptance plus a new artifact are required.

### 2. Package bytes not inspected in this workspace

The GitHub Actions artifact metadata is recorded, but direct ZIP download failed with `EOF`. No actual release ZIP member list, embedded ZIP size/hash, per-member size/hash, config-template values, helper inclusion, or secret scan was independently verified here. CI-reported hashes and bundle details remain labeled as such in [RELEASE_CONTENTS.md](RELEASE_CONTENTS.md). Owner-side artifact download and verification is a pre-install hard gate.

### 3. Production network trust and encryption

Control listeners validate bind/endpoint addresses and use authenticated HMAC requests, but the application protocol does **not encrypt traffic**. Restrict control ports to provider-approved private networking and narrow ACLs. Do not expose control ports publicly. If private routing is unavailable, stop and obtain a separately reviewed secure network design; documentation does not provide or configure a tunnel.

### 4. Player forwarding/authentication

The disposable harness used offline clients and Velocity `forwarding-mode=none`. That setup does not certify production authentication, player identity forwarding, IP forwarding, or secure Velocity-to-Paper trust. Preserve the existing production proxy configuration and have the owner/provider configure and test secure forwarding for the exact Paper/Velocity deployment before allowing players.

### 5. Dependency and runtime provenance

Staging used Paper 1.21.4 build 232 on Java 21, Velocity 4.3.1 build 45 with Java 25 runtime/toolchain, and Citizens 2.0.37 build 3714. CI did not have an independently published upstream checksum for that Citizens build. The staging matrix is the evidence boundary; later versions or other panel images are unverified until tested.

## Architecture and operational facts

- One dedicated Paper backend JVM hosts concurrent network matches. It is not one Pterodactyl server, process, allocation, or container per match.
- Existing Hub **or** Minigames Paper frontend runs the frontend role with Citizens; Citizens NPC numeric ID and UUID are persisted together. Binding is invalidated if the NPC UUID no longer matches.
- Velocity remains the player-facing proxy and game-route authority; plugin control listeners are separate from game ports.
- Backend state and managed-world ownership markers are persisted under plugin data; generated worlds are under the Paper world container as `mr_match_<id>_<generation>`. Keep both locations backed up. Unresolved markers are not silently reused; ambiguous cleanup/startup state is fail-closed and requires explicit operator reconciliation.
- Backend `max-matches` default 32 is a configured capacity limit, not a measured safe concurrency target or performance promise. Resource values need owner load testing.
- Match cleanup/snapshot recovery uncertainty must be preserved and escalated; no manual deletion or force-reset procedure is supplied.

## Before any production acceptance

1. Owner verifies artifact provenance, archive/member hashes, exact files, templates/scripts, and absence of secrets/private/staging values, as directed in [release contents](RELEASE_CONTENTS.md).
2. Owner resolves the command fallback requirement (or formally accepts NPC-only entry) and records that decision.
3. Provider confirms Paper/Velocity/Citizens versions, Java runtime images, persistent storage, private routes, port allocations, ACLs, and backup/restore coverage.
4. Owner/security review control-channel exposure and lack of transport encryption; limit network reachability accordingly.
5. Owner/provider implements secure player forwarding/authentication without copying the harness's offline/`none` forwarding configuration.
6. Owner generates a strong shared secret out-of-band, stores it only in protected process environments, verifies same bytes at all three services, and protects logs/backups.
7. Owner performs ordered staging-like checks in a private maintenance window, including NPC UUID binding, match lifecycle, player return, world cleanup, restart/recovery behavior, and rollback. Production user traffic remains disabled until explicitly approved.
8. Owner observes load, capacity, storage growth, recovery, and plugin/server health using an owner-approved test plan. No throughput/concurrency guarantee is asserted here.
9. Owner records residual risks, change approval, rollback decision, and explicit acceptance. The handoff author and CI run do not accept production on the owner's behalf.
