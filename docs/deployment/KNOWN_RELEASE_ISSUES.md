# Network join fallback — validated-release status

## `/mr join` is absent from the validated 1.3.0 frontend role

The exact validated runtime baseline is `9ef636266a96348fc7fc6b7051fb6dbee2df5bec`. In that commit, Paper `plugin.yml` declares `maceroulette` (alias `mr`), but `MaceRoulettePlugin.onEnable()` attaches the `MaceRouletteCommand` executor only after the standalone-role branch. In `network.role: frontend`, the plugin attaches `/mrnetwork` and returns. Consequently the released 1.3.0 frontend has no `/mr join` behavior. The exact-baseline staging acceptance validated Citizens NPC admission, not the command.

## Candidate fix in this worktree — not accepted yet

The current working tree adds `NetworkJoinCommand` on the frontend role only. `/mr join` delegates to `NetworkFrontend.requestEntry`, the same authenticated `RESERVE_REQUEST` path used by Citizens. The backend remains the only allocator and membership authority. Both entry methods share `maceroulette.play`, a per-player in-flight guard, and a rate limit; the standalone executor remains on its existing branch. Player-safe response mapping and a real-client acceptance path were added.

This candidate is **not yet compiled, complete-suite tested, CI-run, or live-accepted**. Local Java/Javac is unavailable. Its new code is not included in the old 1.3.0 ZIP. Do not deploy or advertise `/mr join` based on this source-only change. It requires a new validated commit, successful CI (including the live Paper/Citizens/Velocity/Mineflayer acceptance), and a newly generated artifact. Do not replace the old release artifact or claim it contains the fix.

### Candidate command contract

- Syntax: `/mr join` or `/maceroulette join`, on a Paper server configured with `network.role: frontend`.
- Permission: `maceroulette.play` (Paper descriptor default `true`); Citizens admission uses the same permission in the candidate.
- The frontend only submits a normal authenticated admission request to Velocity. It does not create matches or memberships. Backend reservation and verified arrival remain mandatory.
- Pending transfers receive “Connecting…” feedback. Backend unavailable/timeout, full capacity, in-progress duplicate, already-attached player, and provisioning rejection each receive non-authoritative player feedback; success is not announced as joined until Velocity confirms backend admission.
- Repeated command/NPC requests from the same frontend are subject to the shared in-flight/rate-limit guard. Backend allocator idempotency and Velocity per-player transfer serialization remain authoritative for duplicate membership protection.

## Release and owner action

Until a new build passes the full acceptance suite, retain the 1.3.0 deployment documentation's limitation: use the tested Citizens NPC path only, or stop if command fallback is a hard requirement. There is no production installation or acceptance claim in this repository handoff.
