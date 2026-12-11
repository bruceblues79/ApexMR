# Centripetal Phase 01: Project Initialization Plan

## 1. Document Status

- Phase: 01 - project initialization and welcome screen
- Status: completed, agent-verified, and human-accepted (2026-12-11); see the
  companion handoff `centripetal-phase-01-initialization-plan_hf.markdown`
- Workspace: `/Users/bytedance/Documents/ApexMR`
- Target platform: PICO Spatial SDK
- Target SDK line: 6.2
- CLI: `pico-cli`

## 2. Naming

The directory name, project name, package name, and display name are independent
concepts and are intentionally not forced into one string:

| Item | Value |
| --- | --- |
| Workspace / root directory | `ApexMR` |
| Project name (`--name`) | `centripetal` |
| Package name / applicationId | `com.apexmr.centripetal` |
| Game display name (`android:label`) | `Centripetal` |
| Meaning | Centripetal force / 向心力 |

Rationale:

- The package name is the immutable per-device and store identity. It follows the
  reverse-domain, multi-segment Android convention (`com.apexmr.centripetal`) so
  that Gradle, `pico-cli`, and future store submission accept it without warnings.
  A single-segment package name such as `centripetal` is avoided.
- `ApexMR` represents the product/workspace family and is kept as the package
  prefix rather than used as the game's own identity.
- The display name is presentation-only text and can be changed later without
  affecting installation identity.
- The root directory name has no effect on compilation or installation.

Before initialization, verify that the installed `pico-cli` accepts
`com.apexmr.centripetal`. If it rejects the value, stop and confirm a revised
package name instead of silently changing it.

## 3. Root Directory Layout

The workspace root contains the generated application project and three dedicated
content directories:

```text
ApexMR/
├── app/                         # Generated Spatial SDK application module
├── spatial-editor-content/      # PICO Spatial Editor projects and scene content
├── documents/plan/              # Plans, specifications, and handoff documents
│   └── centripetal-phase-01-initialization-plan.md
├── art-assets/                  # Source art, textures, audio, and exported assets
├── gradle/
├── build.gradle.kts
├── settings.gradle.kts
└── gradle.properties
```

Directory responsibilities:

- `spatial-editor-content/`: editable Spatial Editor source content only.
- `documents/plan/`: planning and implementation documentation.
- `art-assets/`: original art sources and reusable exported assets.
- `app/`: generated application code and runtime resources.

## 4. Initialization Plan

### 4.1 Preflight

1. Confirm the workspace contains no conflicting generated project files.
2. Run `pico-cli doctor --platform spatial`.
3. Confirm Spatial SDK 6.2 and the required Android/Gradle toolchain are available.
4. Validate that project name `centripetal` and package name
   `com.apexmr.centripetal` are accepted.
5. Preserve the three root content directories during project generation.

### 4.2 Create the Project

Run from `/Users/bytedance/Documents/ApexMR`:

```bash
pico-cli project create \
  --sdk-type spatial \
  --template stage \
  --dir . \
  --name centripetal \
  --package com.apexmr.centripetal \
  --sdk 6.2
```

Do not use `--force` unless generated-file conflicts have been reviewed explicitly.

After creation:

1. Run `pico-cli project detect --project .`.
2. Run `pico-cli project configure --platform spatial --project . --agent-tool current --yes`.
3. Run `pico-cli project compat --dir . --strict`.
4. Record the generated SDK, Gradle, and package configuration.

## 5. Runtime Structure

Remove the Stage template's demonstration content and retain one runtime path:

```text
Application launch
        |
        v
MainStage
StageStyle.Mixed
        |
        v
WelcomeScreen
        |
        v
LET'S RIDER
```

Planned source ownership:

```text
app/src/main/
├── AndroidManifest.xml
├── java/com/apexmr/centripetal/
│   ├── MainActivity.kt
│   ├── CentripetalApp.kt
│   ├── stage/
│   │   └── MainStage.kt
│   └── ui/
│       └── WelcomeScreen.kt
└── res/
```

The exact generated entry-point filenames may differ by template version. Reuse the
template's current architecture where possible; do not create duplicate application
entry points solely to match this illustrative tree.

## 6. Stage Behavior

1. Launch directly into a single Stage named `MainStage`.
2. Open it with `StageStyle.Mixed`.
3. Do not require an intermediate "Open Stage" button.
4. Do not show the template home page before entering the Stage.
5. Remove all template models, sample panels, labels, lights, and demo controls that
   are not required by the Mixed Stage runtime.
6. Keep real-world passthrough visible.

## 7. WelcomeScreen

The Stage contains exactly one spatial panel:

- Component name: `WelcomeScreen`
- Size: large enough to be the clear primary interface
- Placement: centered in front of the user at a comfortable reading distance
- Content: one button only
- Button label: `LET'S RIDER`
- Button behavior in Phase 01: visual interaction state only; no navigation yet
- Excluded content: title, description, logo, secondary buttons, models, and
  decorative scene objects

## 8. Verification Plan

Phase 01 has no business logic yet, so there are no JVM unit tests, no
instrumentation test scaffolding, and no coverage targets. Verification is a
single lightweight smoke check: build, launch on the emulator, and verify the
visible result. Real unit testing starts in Phase 02 once state and gameplay
logic exist.

### 8.1 Build

1. Run `pico-cli project compat --dir . --strict` and resolve any reported
   compatibility issue.
2. Build the debug APK through the Gradle task supplied by the generated
   template.
3. Stop at the first build error; do not proceed until the build is clean.

### 8.2 Emulator Launch and Install

1. Run `pico-cli emulator doctor` (and `emulator setup` only when prerequisites
   are missing). If the emulator image is not installed, report the one-time
   download cost before installing; do not download silently.
2. Start the emulator with `pico-cli emulator start` and wait for adb readiness.
3. Install and launch the build:
   - `pico-cli app install <debug-apk> --replace`
   - `pico-cli app launch com.apexmr.centripetal`

### 8.3 Runtime Checks (Agent-Verified, No Test Code)

Using `pico-cli` runtime tools, confirm with reproducible evidence rather than
verbal claims:

1. The app opens directly into `MainStage` with no template home page or
   "Open Stage" intermediate window flashing first.
2. The Stage style is Mixed (`scene-inspector` / semantic node evidence).
3. Exactly one large `WelcomeScreen` panel and one button are present, with no
   template demo models, panels, labels, or controls remaining.
4. The button label is exactly `LET'S RIDER` and it shows normal interaction
   state but performs no navigation in Phase 01.
5. `pico-cli app logcat` / `watch-crash` show no crash and no relevant errors.

### 8.4 Screenshot to Feishu

After the emulator is fully launched and the above runtime checks pass:

1. Capture the current view with
   `pico-cli capture screenshot --spatial --out <relative-png-path>`, saving the
   PNG inside the workspace (for example under a non-source evidence folder).
2. Send the screenshot to the Feishu bot conversation using
   `lark-cli im +messages-send --as bot --user-id <self-open-id> --image <relative-png-path>`.
3. The screenshot is the human-readable confirmation artifact for Phase 01;
   no separate test report is produced.

Known limitation: the emulator emulates passthrough with a virtual background
and cannot validate real-room mixed-reality perception, panel comfort, or
perceived size. Those subjective checks are deferred to a short headset review
later; the emulator only validates configuration, panel structure, and
interaction.

## 9. Phase 01 Completion Criteria

Phase 01 is complete only when:

- The project initializes successfully with the approved project and package
  identifiers.
- The application builds and launches on the emulator.
- Mixed Stage is the default startup experience.
- `WelcomeScreen` is the only spatial content.
- `LET'S RIDER` is the only visible control.
- The smoke checks in Section 8 pass and the emulator screenshot is sent to the
  Feishu bot conversation.
- No Phase 02 gameplay behavior has been added.

## 10. Out of Scope

- Button navigation or game-state transition
- Motorcycle, track, environment, or riding mechanics
- Spatial Editor scene production
- Final visual identity, typography, sound, or animation
- Turning, acceleration, braking, scoring, and full gameplay
