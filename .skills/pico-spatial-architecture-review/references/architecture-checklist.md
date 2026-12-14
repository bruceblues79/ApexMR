# PICO Spatial Project Architecture Checklist

Apply these rules to domain 3D content. Compose-owned attachment panels and their one-time UI
placement are not domain assets unless they also own gameplay or scene behavior.

## C — Compose Boundary

### C1 — Compose expresses UI and intent

`PASS` when composables render observed state, request permissions, bind lifecycle, and send
commands or intents to a ViewModel.

`FAIL` when Compose callbacks contain domain simulation, tracking interpretation, control solving,
or other logic that determines continuous 3D behavior.

### C2 — Compose does not manage domain 3D assets

`PASS` when domain model loading, Entity construction, resource creation, scene attachment,
detachment and destruction are delegated through a ViewModel to a Repository.

`FAIL` when a composable or `SpatialView` callback directly loads domain assets, creates domain
meshes/materials/entities, or owns their cleanup. One-time attachment and positioning of a
Compose UI panel is allowed.

### C3 — Compose does not drive continuous 3D state

`PASS` when per-frame, sensor-driven and gameplay-driven Entity or Component changes occur in ECS
Systems.

`FAIL` when recomposition, `SpatialView.update`, Compose state, effects or UI callbacks form the
continuous update loop for domain transforms, animation, physics or interaction state.

## V — ViewModel and Repository Boundary

### V1 — ViewModel bridges UI lifetime and domain ownership

`PASS` when the ViewModel receives UI intents, exposes read-only presentation state, coordinates
foreground/leave events, and delegates asset or audio ownership to injected Repositories.

`FAIL` when Compose constructs or retains domain assets without that bridge, or when the ViewModel
implements per-frame domain behavior.

### V2 — Repository owns managed resources

`PASS` when each Repository has explicit acquisition and release paths for its assets, audio,
Entities and SDK resources, and returns a bounded ownership handle when appropriate.

`FAIL` when ownership is split, cleanup has no identifiable owner, or callers must know internal
resource graphs to release them.

### V3 — Dependency direction is explicit

`PASS` when dependencies enter through constructors or explicit factories and UI code depends on
interfaces or domain entry points rather than resource internals.

`FAIL` when Systems reach into Compose/ViewModel objects, Repositories depend on composables, or
global mutable registries hide ownership.

## T — TESS

TESS means thin command, explicit state, single truth and simple system.

### T1 — Thin command

`PASS` when UI/ViewModel commands contain intent and arguments only, and a System consumes them
once or converts them into an explicit state transition.

`FAIL` when commands execute multi-step scene mutation, carry hidden mutable behavior, or invoke
System internals directly. Lambdas stored as cross-layer commands require special scrutiny.

### T2 — Explicit state

`PASS` when domain modes, requests, validity, ownership and transition inputs are represented by
named fields or sealed states with inspectable meaning.

`FAIL` when behavior depends on call order, nullable object presence, incidental Entity state,
untracked callbacks, or mutable fields whose transition meaning is implicit.

### T3 — Single truth

`PASS` when each domain fact has one authoritative mutable owner. UI flows, logs and render values
may be derived projections if they cannot independently change the fact.

`FAIL` when the same mode, pose, grip, tracking frame or lifecycle fact can be independently
mutated in multiple Components, Systems, ViewModels or Compose states.

### T4 — Simple System

`PASS` when a System has one named state-transition responsibility and communicates through
explicit ECS data. Instrumentation supporting that responsibility is allowed.

`FAIL` when one System owns unrelated sensing, solving, rendering, persistence or UI projection,
or directly controls another System's lifecycle. Splitting code is not sufficient if both pieces
still share hidden mutable state.

### T5 — Disable isolation

`PASS` when removing a System leaves shared state valid and consumers degrade through explicit
missing/stale/disabled state.

`FAIL` when another System requires its private fields, callbacks or cleanup side effects, or when
disablement leaves apparently valid stale truth. Static source can establish the contract shape,
but actual disable behavior remains `NOT_VERIFIED` without a targeted test.

## S — System State

### S1 — No authoritative domain state in System fields

`PASS` when state that affects future domain output is stored in ECS Components or another
explicit domain state owner queried by the System.

`FAIL` when mutable System fields contain control mode, simulation time, current pose, grip state,
progression, pending transition or other authoritative history needed to determine future output.

The following System-local operational state is allowed when lifecycle-scoped and reconstructible:

- SDK provider and listener handles;
- thread-safe callback inboxes;
- query or lookup caches;
- instrumentation buffers;
- last-seen tokens used only to suppress duplicate work.

If losing a field changes domain behavior rather than causing safe reinitialization from explicit
state, treat it as authoritative.

### S2 — Systems communicate through explicit state

`PASS` when Systems query Components or consume typed events/commands.

`FAIL` when Systems call one another, share mutable singleton objects, or exchange opaque
callbacks that conceal ownership and ordering.

### S3 — Lifecycle state is bounded

`PASS` when registration, ownership change, foreground loss and teardown visibly invalidate local
handles and domain truth.

`FAIL` when a System can retain a previous scene, Entity, provider, listener or owner after its
scope ends.

## D — Components as Data

### D1 — Components are data-oriented

`PASS` when a Component holds explicit ECS state and only SDK-required mechanics such as `clone`,
plus side-effect-free validation or derived-value helpers when justified.

`FAIL` when a Component loads resources, mutates Entity graphs, writes materials/transforms,
starts or stops services, persists data, logs behavior, or performs multi-step domain transitions.

### D2 — Component references preserve ownership

`PASS` when Entity/resource references in a Component are a deliberate scene-scoped index with one
external owner responsible for destruction.

`FAIL` when a Component ambiguously owns resources, captures UI/container lifetimes, or can outlive
the scene objects it references without explicit invalidation.

### D3 — Component transitions are inspectable

`PASS` when request and result fields have clear producer and consumer ownership, and one-shot
requests are acknowledged or cleared by the consuming System.

`FAIL` when multiple writers exist, requests can be replayed accidentally, or state validity is
encoded only through nullability without a defined transition.

## H — Hand Tracking

### H1 — Tracking is initialized in its System

`PASS` when the HandTracking System constructs, starts, stops and releases the provider/listener
inside its own lifecycle.

`FAIL` when Compose, ViewModel or an unrelated Repository owns the continuous tracking provider,
or multiple Systems independently start providers for the same truth.

### H2 — One published hand truth

`PASS` when the tracking path publishes one explicit frame/snapshot containing source time,
receipt time, validity and both hands as applicable, and consumers query that state.

`FAIL` when consumers query the SDK provider independently, maintain competing snapshots, or
cannot distinguish missing, stale and valid input.

### H3 — Callback handoff is bounded

`PASS` when SDK callbacks only coalesce or enqueue data through a thread-safe bounded handoff, and
ECS publication/entity conversion occurs on the System update path.

`FAIL` when callbacks mutate Entities/Components directly, feed Compose state at sensor rate, or
use an unbounded queue without a demonstrated need.

### H4 — Loss and freshness are explicit

`PASS` when source timestamps or sequence IDs support duplicate detection, freshness has an
explicit threshold, and stop/loss invalidates the published truth.

`FAIL` when the last frame remains apparently valid indefinitely, wall-clock domains are mixed
without conversion, or consumers infer validity from object presence alone.

## L — Static Lifecycle and Thread Safety

### L1 — Acquire/release pairs are visible

Check System register/unregister, provider start/stop, listener add/remove, Entity add/remove/
destroy, resource create/close and coroutine launch/cancel paths.

`FAIL` only when source proves a missing or split owner. Whether cleanup succeeds at runtime is
`NOT_VERIFIED`.

### L2 — ECS mutation stays on the valid thread

`PASS` when callbacks and background work hand data back before Entity/Component mutation.

`FAIL` when source directly mutates ECS objects from tracking, I/O or arbitrary callbacks.

Thread annotations and runtime scheduling that are unavailable in source remain `NOT_VERIFIED`;
query version-matched SDK guidance before making an SDK-specific claim.

## Required Runtime Follow-up

Static `PASS` cannot prove these claims:

- the tracking provider actually starts and stops;
- timestamps remain monotonic and frames meet freshness bounds;
- unregistering one System preserves intended degradation;
- Entity/resource cleanup succeeds;
- System order is stable or irrelevant;
- frame time and allocation budgets are met.

Name the smallest targeted test, log, Scene Inspector observation or trace needed when any of these
claims matters to the requested assessment.
