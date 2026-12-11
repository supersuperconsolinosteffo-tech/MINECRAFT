# Network join fallback — validated-release status

## `/mr join` is absent from the validated 1.3.0 frontend role

The exact validated runtime baseline is `9ef636266a96348fc7fc6b7051fb6dbee2df5bec`. In that commit, Paper `plugin.yml` declares `maceroulette` (alias `mr`), but `MaceRoulettePlugin.onEnable()` attaches the `MaceRouletteCommand` executor only after the standalone-role branch. In `network.role: frontend`, the plugin attaches `/mrnetwork` and returns. Consequently the released 1.3.0 frontend has no `/mr join` behavior. The exact-baseline staging acceptance validated Citizens NPC admission, not the command.

## Candidate fix in this worktree — not accepted yet

The current working tree adds `NetworkJoinCommand` on the frontend role only. `/mr join` delegates to `NetworkFrontend.requestEntry`, the same authenticated `RESERVE_REQUEST` path used by Citizens. The backend remains the only allocator and membership authority. Both entry methods share `maceroulette.play`, a per-player in-flight guard, and a rate limit; the standalone executor remains on its existing branch. Player-safe response mapping and a real-client acceptance path were added.

Candidate source commit `6c17da31546c01712595ee984486e6b35e27c322` was compiled in CI with the configured Java 21 Paper toolchain and Java 25 Velocity annotation-processor runtime. Both reproducible builds passed, and all 446 server-independent assertions passed. The full CI job nevertheless **failed** in `Validate isolated Minecraft integration harness`: `test_network_join_command_reuses_frontend_admission_and_preserves_role_separation` expects the Velocity source to contain the admission-confirmation failure message `Mace Roulette could not confirm your admission`, but that message is absent. The job stopped before runtime acquisition and real disposable Paper/Citizens/Velocity acceptance. Therefore `/mr join` is **not live-accepted**. Run: [48900118839](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/48900118839).

CI built a candidate ZIP during its pre-test build stage, but it is not a release: the live acceptance and artifact round-trip gates did not run. Its Actions artifact is `MaceRoulette-6c17da31546c01712595ee984486e6b35e27c322` (artifact ID `16582013995`), with outer archive metadata digest `sha256:a5c058dd869bf523b4e9148a9b0c6d279c806456a429d947a12454239ded13cf`. CI reported the inner 1.3.0 ZIP as 731,188 bytes with SHA-256 `85ef8deb5763bfa3238a08c7d40f60206595a7d14a60aef3bd0df2a20c30fa48`; these are distinct from the outer archive digest and are not independent local verification. The old validated 1.3.0 artifact remains unchanged. Do not install the candidate artifact or advertise `/mr join` until the harness issue is resolved and a new exact source commit passes full CI including real live acceptance and artifact round-trip.

### Candidate command contract

- Syntax: `/mr join` or `/maceroulette join`, on a Paper server configured with `network.role: frontend`.
- Permission: `maceroulette.play` (Paper descriptor default `true`); Citizens admission uses the same permission in the candidate.
- The frontend only submits a normal authenticated admission request to Velocity. It does not create matches or memberships. Backend reservation and verified arrival remain mandatory.
- Pending transfers receive “Connecting…” feedback. Backend unavailable/timeout, full capacity, in-progress duplicate, already-attached player, and provisioning rejection each receive non-authoritative player feedback; success is not announced as joined until Velocity confirms backend admission.
- Repeated command/NPC requests from the same frontend are subject to the shared in-flight/rate-limit guard. Backend allocator idempotency and Velocity per-player transfer serialization remain authoritative for duplicate membership protection.

## Release and owner action

Until a new build passes the full acceptance suite, retain the 1.3.0 deployment documentation's limitation: use the tested Citizens NPC path only, or stop if command fallback is a hard requirement. There is no production installation or acceptance claim in this repository handoff.
