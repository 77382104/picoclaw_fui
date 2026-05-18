# Android Daemon Model

## 1. Decision
This document records the agreed Android runtime direction for ZeroClaw on
custom Android systems.

The agreed model is:

- The Android app continues to use and manage the ZeroClaw data directories.
- The Android app continues to provide start/stop controls for ZeroClaw.
- The ZeroClaw process itself must be a truly independent daemon and must not
  depend on the app process staying alive.

This means the app keeps control-plane and storage responsibilities, while the
daemon owns its own lifetime.

## 2. Goals

- The app may be killed without terminating ZeroClaw.
- The app remains the UI and operator console for ZeroClaw.
- The app can initialize, reset, inspect, and manage the runtime directory.
- The app can request ZeroClaw to start or stop.
- ZeroClaw logs should remain readable from the app, but the daemon should own
  the authoritative runtime log.

## 3. Responsibilities

### App-side responsibilities

The Android app is expected to keep these responsibilities:

- Runtime directory management
- Seed file synchronization from APK bundled assets
- Config file management
- Runtime reset/reinitialize flows
- Runtime status/health queries
- User-facing start/stop controls
- Dashboard/log display

In short, the app owns:

- control-plane UI
- runtime directory management
- runtime inspection

### Daemon-side responsibilities

ZeroClaw itself must own:

- actual process lifetime
- background persistence
- restart policy
- runtime log production
- health endpoint serving

In short, the daemon owns:

- process lifetime
- execution
- self-observability

## 4. Non-goals

The app must no longer be treated as the process supervisor for ZeroClaw.

The following design is explicitly not the target model:

- app starts `zeroclaw` via `ProcessBuilder` and keeps ownership of the process
- app reads the daemon stdout forever to keep logs alive
- app `onDestroy()` implies `zeroclaw` must be killed
- app foreground service existence is treated as equivalent to daemon existence

## 5. Target path model

Current agreed runtime directory layout:

- `home`: `context.filesDir/zeroclaw`
- `binary`: `context.filesDir/zeroclaw/zeroclaw`
- `workspace`: `context.filesDir/zeroclaw/.zeroclaw`
- `config`: `context.filesDir/zeroclaw/.zeroclaw/config.toml`
- `dist`: `context.filesDir/zeroclaw/web/dist`
- `log`: `context.filesDir/zeroclaw/zeroclaw.log`

These paths are still app-managed in the current plan.

If the platform later moves to a system-owned data directory such as
`/data/zeroclaw`, the same logical model still applies, but the app must use
the new path source.

## 6. Startup and initialization policy

### Normal app startup

On normal app startup:

- Copy bundled runtime files from `jniLibs/<abi>/` into
  `context.filesDir/zeroclaw` using copy-if-missing semantics.
- Existing files are preserved.
- Missing files are restored from bundled seeds.

This is intended to make normal app startup non-destructive.

### Reset / initialize action

When the user presses the initialize/reset button:

- Ask for explicit confirmation in the UI.
- Remove all runtime contents under `context.filesDir/zeroclaw`
  except `zeroclaw.log`.
- Copy the bundled `jniLibs/<abi>/` contents back into
  `context.filesDir/zeroclaw`.
- If APK bundled runtime seeds are unavailable, fall back to a secondary
  initialization path.

The meaning of initialize/reset is:

- restore runtime contents to the APK bundled initial state
- preserve logs only

## 7. Process control model

The app still exposes start/stop actions, but those actions must no longer be
implemented as direct child-process management.

Target model:

- `start` means request the independent daemon to run
- `stop` means request the independent daemon to stop
- `status` means inspect daemon state, not app process state

Candidate control implementations include:

- Android system property based control
- local socket control
- binder/system service control

For custom Android systems, property-based init control is the preferred
initial implementation unless a stronger platform-specific mechanism already
exists.

## 8. Current mismatch in codebase

The current Android implementation still mixes two models:

- app-managed runtime directory
- app-supervised runtime process

This causes `ZeroClawService.kt` to carry too many responsibilities:

- path management
- initialization
- migration
- process spawning
- process stopping
- log bridging
- health probing
- foreground service lifecycle

This file currently acts as:

- runtime storage manager
- runtime installer
- process supervisor
- log collector
- runtime probe
- Android service host

That is too much for the agreed target architecture.

## 9. Recommended Android-side split

The long-term Android-side split should be:

### RuntimeStorage

Responsibilities:

- path definitions
- seed sync
- reset/reinitialize
- migration
- config read/write
- log path access

### RuntimeProbe

Responsibilities:

- health checks
- pid discovery
- cmdline validation
- version detection
- dashboard endpoint discovery

### RuntimeController

Responsibilities:

- start
- stop
- restart
- autostart enable/disable

Important:

- this layer should not use `ProcessBuilder` as the primary production path
- it should control the independent daemon through the chosen system mechanism

### RuntimeMethodChannel

Responsibilities:

- Flutter/Android bridge only
- minimal orchestration
- no process-supervisor semantics

## 10. Transition guidance

The transition should proceed in this order:

1. Keep app-managed directory logic.
2. Keep Flutter-facing API shape where possible.
3. Replace app child-process startup/stop with daemon control operations.
4. Remove app-owned process supervision.
5. Move authoritative logging to the daemon/system side.

## 11. What the app should still be allowed to do

The app is still allowed to:

- initialize runtime contents
- reset runtime contents
- read and edit config
- inspect health
- show logs
- request daemon start/stop
- surface dashboard information

The app should not be the reason the daemon stays alive.

## 12. What "independent daemon" means here

For this project, "independent daemon" means:

- ZeroClaw can continue running if the APK process dies.
- ZeroClaw lifecycle is not tied to Flutter activity or app service lifetime.
- App reconnects to ZeroClaw instead of owning ZeroClaw.
- Start/stop remain user-visible app actions, but the underlying runtime is not
  a mere app child process.
