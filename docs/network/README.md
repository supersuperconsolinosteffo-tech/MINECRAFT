# Mace Roulette Network — Design Package

**Status:** Option B deployment topology and one-backend-JVM hosting are user-approved constraints. The current package includes Phase 0 research/audit, Phase 1 design and acceptance records, Phase 2 discovery, and the Phase 2.2 architecture decision gate. No runtime implementation is authorized.

> **Current gate:** [`PHASE2_2_ARCHITECTURE_DECISION_GATE.md`](PHASE2_2_ARCHITECTURE_DECISION_GATE.md) documents the evidence-backed architecture decisions and unresolved owner gates. Verdict C: not cleared for implementation. Phase 1.7 remains **CONDITIONALLY ACCEPTED — SPECIFIC GATES REQUIRED**; its high-risk gates remain in force. Historical audit/review documents are unchanged.

## Read in this order

1. [PHASE2_5_DOCUMENTATION_RECOVERY.md](PHASE2_5_DOCUMENTATION_RECOVERY.md) — reconstruction provenance and historical-integrity limits.
2. [PHASE2_2_ARCHITECTURE_DECISION_GATE.md](PHASE2_2_ARCHITECTURE_DECISION_GATE.md) — current decision disposition, evidence limits, owner decisions, and implementation blockers.
2. [PHASE2_1_GAP_CLOSURE.md](PHASE2_1_GAP_CLOSURE.md) and [PHASE2_DISCOVERY_SPECIFICATION.md](PHASE2_DISCOVERY_SPECIFICATION.md) — detailed Phase 2 evidence, risks, and future experiment criteria.
3. [PHASE1_TECHNICAL_DESIGN.md](PHASE1_TECHNICAL_DESIGN.md) — full target design, source mapping, lifecycle/admission, packaging, world/recovery, Velocity protocol, operations, compatibility, benchmark, milestones, tests, risks and open approvals.
4. [ARCHITECTURE.md](ARCHITECTURE.md) — concise target architecture and fixed invariants.
5. [OPEN_DECISIONS.md](OPEN_DECISIONS.md) — approved constraints, evidence and genuinely unresolved approvals/inputs.
6. [IMPLEMENTATION_ROADMAP.md](IMPLEMENTATION_ROADMAP.md) — gated future implementation order and exit criteria; planning only.
7. [CODEBASE_AUDIT.md](CODEBASE_AUDIT.md) — Phase 0 source findings, reuse/refactor boundaries and hazards.
8. [RESEARCH.md](RESEARCH.md) — public platform/API and open-source evidence, with limits.
9. [TEST_PLAN.md](TEST_PLAN.md) — headless, Paper, packet-capture, human-client, proxy and soak test catalogue.

## Fixed target and behavior

- Configurable existing Hub **or** Minigames Paper front end with Citizens NPC → Velocity → **one** dedicated Mace Roulette Paper backend. Every concurrent match runs inside that one backend Paper JVM; no process/container/server per match.
- Frontend owns Citizens binding and entry intent only, never match state, arenas, players or matchmaking. Backend owns all active instance state and continues matches through frontend outage.
- Citizens identity uses numeric ID plus UUID; allocator chooses the lowest eligible numeric instance ID.
- Each instance has independent resources and audiences. Match size 4–8 admitted players; fourth successful admission starts countdown, late arrivals do not reset it, below-four departure cancels, ninth rejected from full instance, every count is actual admitted `n/8`.
- A reservation consumes capacity but is not membership/countdown occupancy. Commit only after successful backend arrival, safe teleport and token/readiness revalidation.
- Play Again excludes source instance; failure preserves a non-playing source spectator. Back/automatic return requires correlated, failure-aware transfer results. Restoration/cleanup failure quarantines.
- Legacy `BlockJournal` is not trusted for recovery. Recovery must prove instance/world ownership and complete before READY/allocation.

## Evidence and limits

The existing plugin is single-match; multiple managers/listeners, UI, tasks, packet renderer and fixed world journals need instance ownership. Official Paper 1.21.1 Javadocs expose candidate world/chunk/teleport APIs; Velocity 3.3.0 API docs and current Citizens docs were inspected, but no deployment versions are selected. Repository build metadata targets Paper API 1.21.4 while code comments reference Paper 1.21.1 / Java 21. Exact version compatibility remains unverified.

The Phase 1 work is static research/design only. No implementation, build, tests, proxy, live server, packet capture, client visual check or benchmark was run. See the technical design for the full evidence labels and explicit unperformed work. No numeric instance cap is claimed.

## Approval gate

Only the Option B topology and fixed gameplay/admission constraints are approved. The Phase 2.2 decision gate records that implementation is **not cleared**: the pre-transfer control plane, fake-ID lifecycle proof, playerdata authority, exact compatibility/package matrix, recovery/cleanup contract, operational security/budgets, and owner policies remain open. See [OPEN_DECISIONS.md](OPEN_DECISIONS.md) and [IMPLEMENTATION_ROADMAP.md](IMPLEMENTATION_ROADMAP.md). Implementation/deployment and runtime experiments require separate explicit authorization. Phase 2.2 changes only `docs/network/` Markdown; historical audit/review documents remain unchanged.
