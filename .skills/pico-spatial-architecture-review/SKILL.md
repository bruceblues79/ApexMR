---
name: pico-spatial-architecture-review
description: Audits PICO Spatial Kotlin architecture for Compose, ViewModel, Repository and ECS TESS conformance. Use for architecture checklists or boundary reviews. Not for general reviews or runtime proof.
---

# PICO Spatial Architecture Checklist

Perform a static source audit. Judge architecture boundaries, ownership and state flow; do not
claim runtime correctness, measured performance or device behavior.

Treat this checklist as project guidance, not an official PICO SDK contract. It only provides
review advice and never decides whether a change can proceed. A failed item is a concern to
discuss. Accept a documented exception when its tradeoff is deliberate, bounded and owned.

## Scope

Choose the narrowest scope that satisfies the request:

1. Use the working-tree diff by default.
2. Use named files or directories when supplied.
3. Audit the whole project only when explicitly requested.

For a change review, inspect affected callers, owners and cleanup paths outside the changed hunks.
Read the nearest `AGENTS.md`, the Spatial SDK BOM declaration and
[architecture checklist](references/architecture-checklist.md) before reaching an assessment.

Use `spatial-quality-review` instead for broad correctness, concurrency or release-readiness
reviews. Use `spatial-sdk-guideline` when a conclusion depends on a version-specific SDK fact.
Static architecture review does not require a build, emulator or device.

## Method

1. Establish the revision and list the Kotlin files in scope.
2. Map the relevant flow from Compose intent through ViewModel and Repository to ECS state and
   System behavior. Include cleanup and sensor input paths when present.
3. Apply only checklist items whose mechanisms exist in scope.
4. Trace every suspected violation across files. A type name, regex hit or mutable field alone is
   not proof.
5. Record one result per applicable item:
   - `PASS` when source evidence proves the rule.
   - `FAIL` when source evidence proves a reachable violation.
   - `NOT_VERIFIED` when static source cannot establish the claim or required source is absent.
   - `NOT_APPLICABLE` when the mechanism is absent.
6. Assign severity only to `FAIL`:
   - `HIGH` for competing truth, off-thread ECS mutation, unowned tracking lifecycle or
     Compose-driven continuous 3D state.
   - `MEDIUM` for a violated ownership boundary, stateful domain System or multi-responsibility
     System that makes behavior order-dependent.
   - `LOW` for local erosion that has no demonstrated competing owner or runtime failure.
7. Group repeated symptoms under the ownership defect that causes them.

## Evidence Contract

Every `FAIL` must include:

- checklist identifier;
- severity;
- clickable file and line range;
- source fact;
- reachable architectural consequence;
- smallest coherent ownership correction.

Every `PASS` must cite the files or symbols that establish it. Never infer runtime freshness,
frame cost, actual cleanup, System-disable behavior or device capability from static shape. Put
those claims under `NOT_VERIFIED` with the exact runtime evidence needed.

## Report

Lead with `NO_CONCERNS`, `CONCERNS` or `NOT_VERIFIED`.

- `NO_CONCERNS` means no applicable static rule failed; it does not certify runtime behavior.
- `CONCERNS` means at least one deviation should be discussed; it does not reject the change.
- `NOT_VERIFIED` means the assessment depends mainly on missing source or runtime evidence.

Then report, in order:

1. Findings by severity.
2. Checklist matrix with ID, status and evidence location.
3. Static limitations and required runtime checks.
4. Scope and revision inspected.

Do not fill the report with style advice. If no findings exist, say so directly and preserve the
remaining `NOT_VERIFIED` items.
