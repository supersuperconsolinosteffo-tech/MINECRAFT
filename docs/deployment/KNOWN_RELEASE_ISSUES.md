# Network entry and release acceptance status

## Earlier `/mr join` failure and correction

The validated 1.3.0 baseline commit `9ef636266a96348fc7fc6b7051fb6dbee2df5bec` declared the `maceroulette` command and `mr` alias but only attached its gameplay executor in standalone mode. The frontend role therefore had NPC admission only.

The first command candidate (commit `6c17da31546c01712595ee984486e6b35e27c322`, CI run [48900118839](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/48900118839)) exposed a real Velocity-side defect: after the proxy transferred a player, a rejected or unconfirmed backend arrival was cancelled and returned to the lobby without an explanatory player message. Its timeout prompt also said to click the NPC, despite the command path. The 1.3.1 correction places the rejection/unconfirmed message in Velocity's backend-arrival failure path, retains reservation cancellation and lobby return, and uses a frontend-neutral timeout prompt. The regression test checks that the message precedes cancellation/return and that timeout cleanup remains present; it does not add a source marker or remove the assertion.

## `/mr join` contract in 1.3.1

- Command: `/mr join` or `/maceroulette join`, on a Paper server with `network.role: frontend`.
- Permission: `maceroulette.play`, descriptor default `true`.
- The Citizens NPC and command use the same `NetworkFrontend.requestEntry` path, authenticated control request, per-player cooldown and in-flight guard.
- The frontend does not allocate matches or declare membership. Velocity validates the source/destination and manages transfer; the backend remains the sole allocator and membership authority. Velocity confirms successful membership only after backend arrival verification.
- Proxy/backend unavailable, full/no-match, already admitted, duplicate/in-progress, rejection, transfer failure, and timeout outcomes return player-safe feedback. A transfer is not reported as joined until the backend confirms it.
- Standalone command handling remains on its existing gameplay executor; the network command executor is registered only for frontend role.

A bundle is eligible for installation only if the workflow run for its exact source SHA is successful, `RELEASE-MANIFEST.json` says `PASS`, the included package inventory/checksums are verified, and the Actions artifact round-trip gate succeeds. See [release contents](RELEASE_CONTENTS.md). This document does not claim production deployment or owner-side acceptance.
