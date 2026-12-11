# Phase 2.5 — Documentation Recovery and Baseline Provenance

**Purpose:** Record the provenance and limits of the documentation-only Git baseline reconstructed after the original Phase 2.2 and Phase 2.3 Git objects could not be recovered.

## Recovery statement

This is a **new documentation-history reconstruction from preserved working-tree content**, not recovery or recreation of the original Phase 2.2/2.3 commit objects. The reconstruction does not claim the original hashes, parent chain, commit metadata, or byte-for-byte historical trees have been recovered.

The checkout used for this reconstruction was `79278572d9ebd1e868251c9a8be24611fc468793` on `arena/c7d1f856-minecraft`. The historical hashes previously associated with Phase 2.1 and Phase 2.2/2.3—`cd67f753a00a49f1d3b26bf6020a19d5e796f188`, `2af29e3f0c274dd38aa44f734d114ea5d16aee50`, and `e8e136ffe296a9ad7f960a4855113222401ac9d1`—were not present in the available local object database. They are historical references only, not reconstructed objects.

## Sources and comparison

The recovered package consists of the documentation present in the working tree, supplemented as comparison evidence by `/tmp/arena-workspace/coding.patch`, `/tmp/arena-workspace/coding.diff`, and `/tmp/arena-workspace/coding-numstat.txt`.

The patch and diff were byte-identical. Their 15 documentation paths matched the 15 changed or untracked documentation files in the worktree; before adding this Phase 2.5 record and its README pointer, a reverse-apply check confirmed those files contained the patch's resulting content, and the staged documentation diff was byte-identical to that patch. No patch was blindly applied. No substantive documentation change was found only in the patch artifacts. The numstat file is change-count evidence, not an independent source tree.

The existing Phase 0–2.3 documents and their contents were preserved as found. The Phase 2.5 README pointer and this provenance record are new additions for the reconstruction; they do not amend the technical conclusions in the earlier records.

## Historical integrity limits

The original Phase 1.5 adversarial audit, Phase 1.7 acceptance review, and Phase 2/2.1 evidence commit trees are unavailable for byte-for-byte comparison. The current files and patch support recovery of their documentation content, but cannot establish original committed bytes, original authorship metadata, or whether an earlier version differed. No claim of exact historical integrity is made. This limitation must remain visible in future history and release notes.

Evidence tags in the technical documents distinguish repository/API observations from historical claims, inferences, recommendations, owner decisions, unresolved issues, and proposed experiments. A recommendation or test plan is not evidence that an owner approved it or that an experiment ran.

## Validated package and fixed decisions

The baseline includes the Phase 0 design/audit/research/test package; Phase 1 technical design, adversarial findings, corrected architecture, and acceptance review; Phase 2 discovery and Phase 2.1 gap closure; and Phase 2.2 decision gate and Phase 2.3 readiness plan. Local Markdown links and anchors were checked. The fixed Option B topology, single backend JVM, backend matchmaking authority, lowest-eligible numeric instance selection, 4–8 admission/countdown policy, source-excluding Play Again, and no-capacity spectator behavior remain documented. Phase 2.2 blockers and Phase 2.3 owner decisions, classifications, scope, and prototype stop rules remain explicit.

This reconstruction does not certify runtime behavior, compatibility, security, capacity, recovery, or release readiness. No source code, build configuration, dependency, plugin metadata, or runtime behavior is changed by this baseline.

## Phase 3A boundary

The next implementation task must use the new commit containing this record as its starting HEAD, not `e8e136ffe296a9ad7f960a4855113222401ac9d1`. Phase 3A remains limited to the separately authorized, isolated pure-Java domain foundation and deterministic tests described in [`PHASE2_3_IMPLEMENTATION_READINESS.md`](PHASE2_3_IMPLEMENTATION_READINESS.md): no plugin-startup wiring, network adapter, world creation, persistence integration, new dependency, or production access. Phase 3A was not started during this documentation recovery.
