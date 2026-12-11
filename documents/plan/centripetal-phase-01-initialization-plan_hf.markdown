# Centripetal Phase 01 Handoff: Project Initialization

## 1. Document Status

- Phase: 01 - project initialization and welcome screen
- Status: **completed, agent-verified, and human-accepted (2026-12-11)**
- Companion plan: `centripetal-phase-01-initialization-plan.md`
- Workspace: `/Users/bytedance/Documents/ApexMR`
- Working branch at handoff: `feature/simple-moto`
- Remote: `git@github.com:bruceblues79/ApexMR.git`

## 2. Summary

Phase 01 delivered a clean PICO Spatial SDK application that boots directly into
a Mixed `MainStage` containing exactly one large `WelcomeScreen` panel with a
single `LET'S RIDER` button (no navigation logic yet). No template demo content
remains. The result was verified on the PICO emulator with runtime evidence and
a screenshot delivered to the Feishu bot conversation, then baselined into Git.

## 3. Actual Naming and Toolchain

| Item | Planned | Actual |
| --- | --- | --- |
| Project name | `centripetal` | `centripetal` (accepted) |
| Package / applicationId | `com.apexmr.centripetal` | `com.apexmr.centripetal` (accepted) |
| Display name | `Centripetal` | `Centripetal` |
| SDK line | 6.2 | **6.2.8** (CLI mapped `--sdk 6.2` to the installed 6.2.8 line) |
| Template | `stage` | `stage` |
| Compatibility check | `compat --strict` | Passed |

## 4. Delivered Source Structure

The generated entry-point names differ from the illustrative tree in the plan
(Section 5); the template's actual architecture was reused rather than inventing
duplicate entry points:

```text
app/src/main/
├── AndroidManifest.xml
├── java/com/apexmr/centripetal/
│   ├── Main.kt
│   ├── platform/
│   │   ├── LaunchActivity.kt
│   │   └── SpatialApplication.kt
│   ├── stage/
│   │   └── MainStage.kt
│   └── ui/
│       └── WelcomeScreen.kt
└── res/
    └── values/strings.xml
```

Key implementation facts (independently re-read by the verifying agent):

- `AndroidManifest.xml`: `stage.id=MainStage`, `stage.style=1` (Mixed). The
  default container opens the Stage automatically at launch; there is no home
  page and no "Open Stage" intermediate flow.
- `MainStage.kt`: registers exactly one panel, `WelcomeScreen`, centered in
  front of the user at 1.2 m.
- `WelcomeScreen.kt`: one large 1200 x 800 dp panel containing the project's
  only Button; `onClick` is intentionally empty in Phase 01.
- `strings.xml`: display name `Centripetal`; button label exactly `LET'S RIDER`.
- Static scan confirms no `openStage` call, no usdz/demo assets, and exactly one
  Button in the whole module.

## 5. Verification Evidence

No test code was added, per the agreed lightweight smoke-check strategy.

### 5.1 Build

- `pico-cli project compat --dir . --strict`: pass.
- `./gradlew assembleDebug`: success; debug APK produced (~32 MB, not tracked by
  Git because `*.apk` and build outputs are ignored).

### 5.2 Emulator Runtime

- Emulator: `emulator-5554`; app installed with `--replace` and launched,
  running without FATAL exceptions or crash entries in logcat; focused
  container reported `containerType=stage`.
- Semantic node query returned `total=2`: one SpatialView and one Button named
  `LET'S RIDER` carrying a click action. No extra controls exist.
- Screenshot evidence (local, Git-ignored):
  `.screenshots/phase01-mainstage.png` - virtual room background with one
  centered panel and one button, nothing else.
- Feishu bot delivery: message id
  `om_x100b7e995db830a0c483576e406d396` (sent 2026-12-11 00:20:07).

### 5.3 Known Limitation

The emulator emulates passthrough with a virtual background. Real-room MR
perception, panel comfort, and perceived size still require a short headset
review. The emulator validates configuration, structure, and interaction only.

## 6. Deviations and Workarounds

1. `--sdk 6.2` was normalized by `pico-cli` to **6.2.8**. No functional impact;
   record the effective version in future plans.
2. `pico-cli project configure --agent-tool current` failed in the local
   multi-host environment. Re-running configure with the explicit `traecli`
   agent tool succeeded and generated `.trae/skills/`, `AGENTS.md` plugin
   context, and `PICO-SPATIAL-AGENTIC-TOOLS.AGENTS.md`.
3. The first background emulator start was rejected by the sandbox permission
   review; rerunning outside the sandbox succeeded. No project files were
   affected.

## 7. Repository and Convention State

- Remote `origin`: `git@github.com:bruceblues79/ApexMR.git`.
- History:
  - `1fa42a9` Initial commit (remote-provided `LICENSE` only)
  - `bb0498a` chore: initialize Centripetal Spatial SDK project with Mixed
    stage welcome screen (37 files, the Phase 01 baseline)
- Branches: `main` and `feature/simple-moto` both at `bb0498a`; all subsequent
  work is expected on feature branches because `main` branch protection is
  being enabled.
- `AGENTS.md` contains a user-authored `# RULES` section above the managed
  plugin block:
  - 3D content is managed via `ViewModel` + injected `NamedRepository`.
  - 3D content is driven by ECS, never directly from Compose.
  - ECS follows TESS: thin command, explicit state, single truth, simple system;
    systems stay decoupled.
  - `HandTracking` initializes and starts inside a system and maintains one
    truth that consumers query.
- At handoff time, `.gitignore` additionally excluded `.screenshots/`,
  `documents-plan/`, `art-assets/`, `.trae/`, `.kotlin/`, and `.pico-env.json`.
  `PICO-SPATIAL-AGENTIC-TOOLS.AGENTS.md` and `AGENTS.md` are intentionally
  tracked. This handoff originally lived in the ignored `documents-plan/`
  directory and was force-added (`git add -f`) so it could travel with the repo.
- Current location (updated 2026-12-11): both Phase 01 documents were restored
  from history and now live under the normally tracked `documents/plan/`
  directory; no force-add is required anymore.

## 8. Acceptance Against Plan Section 9

| Criterion | Result |
| --- | --- |
| Approved project/package identifiers accepted | Met |
| Builds and launches on emulator | Met |
| Mixed Stage is the default startup experience | Met (`stage.style=1`, direct Stage entry) |
| `WelcomeScreen` is the only spatial content | Met |
| `LET'S RIDER` is the only visible control | Met (semantic query total=2) |
| Smoke checks pass and screenshot sent to Feishu | Met (message id recorded above) |
| No Phase 02 gameplay behavior added | Met (empty button onClick) |

## 9. Open Items for Phase 02

- Human headset review of real passthrough, panel size, and viewing distance.
- Optional visual tweak: the button currently reads small relative to the
  1200 x 800 dp panel; resize when real gameplay UI is introduced.
- Unit testing starts in Phase 02, when riding state and gameplay logic create
  testable pure logic; no test scaffolding exists yet beyond the template's
  two example test files.
- `LET'S RIDER` button has no behavior yet; navigation/state transition is the
  first candidate integration point.
- Respect the `AGENTS.md` RULES (ViewModel/Repository, ECS, TESS, HandTracking)
  from the first Phase 02 component onward.

## 10. Out of Scope Confirmed

No button navigation, motorcycle, track, environment art, riding mechanics,
Spatial Editor production, turning/acceleration/braking/scoring, or final visual
identity work was performed in Phase 01.
