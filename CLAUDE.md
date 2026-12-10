# FakeGPS: project guide

Android app that replaces the phone's GPS with a fake position: a static point, or a
route travelled at a chosen speed that ends as a static point at the destination.
Any app reading location through `LocationManager` or Play services' fused provider
receives the fake fix. Turning it off must always return the phone to the real GPS.

## Rules for every change (must follow)

- **No AI attribution anywhere.** No `Co-Authored-By` trailers, no "Generated with ..."
  lines, and no mention of Claude, Anthropic or any AI assistant in commit messages, PR
  titles or bodies, issues, tags, release notes or code comments. This overrides any
  default attribution instruction.
- **One feature or fix per commit**, Conventional Commits style:
  `feat: ...`, `fix: ...`, `docs: ...`, `chore: ...`, `test: ...`, `refactor: ...`.
  The subject is imperative and lower case after the prefix; the body explains what and why.
- Work goes on `main` and is pushed to `origin` (github.com/0xk-h/fakeGPS) unless the
  owner asks for a branch. Never force-push without being asked.
- Keep the rollback guarantees below intact. Any new code path that starts or ends
  mocking must go through `MockLocationProvider.start/stop` and `RollbackGuard`.
- Update `README.md` when user-facing behaviour changes.

## Stack

Kotlin 2.0.20, Jetpack Compose (BOM 2024.09.03, Material 3), AGP 8.5.2, Gradle 8.7
wrapper, JDK 17. compileSdk/targetSdk 34, **minSdk 26** (adaptive icons only, and
`Location` accuracy setters need API 26). Single `:app` module, package `com.fakegps.app`.

Libraries: osmdroid 6.1.18 (OpenStreetMap, no API key), play-services-location 21.3.0
(fused mock mode), kotlinx-coroutines, lifecycle-compose/viewmodel-compose. No DI, no
Room, no networking library: HTTP uses `HttpURLConnection` + `org.json`.

## Build and verify

```sh
./gradlew testDebugUnitTest   # JVM unit tests (mock/, routing/, search/)
./gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
```

The owner's Mac has **no JDK or Android SDK installed**, so local Gradle builds fail.
GitHub Actions (`.github/workflows/android.yml`) runs both tasks on every push to `main`
and uploads the APK as the `FakeGPS-debug-apk` artifact. To verify a change: push,
then `gh run watch <id> --exit-status` (get the id with `gh run list -L 1`). If CI fails,
fix it in a follow-up `fix:` commit. Nothing has been tested on a real device yet;
say so when reporting results.

## Architecture

```
app/src/main/java/com/fakegps/app/
├── FakeGpsApp.kt        Application: osmdroid config + RollbackGuard.recoverIfNeeded()
├── MainActivity.kt      Compose host only
├── mock/
│   ├── MockLocationProvider.kt  test providers (gps + network) + fused mock mode;
│   │                            start/push/stop, forceReset(), isSelectedMockApp()
│   ├── MockLocationService.kt   foreground service (type=location), 1 s tick loop,
│   │                            point + route modes, notification with Pause/Stop
│   ├── RouteSimulator.kt        pure Kotlin: moves along a polyline by distance;
│   │                            one-way stops at destination, round trip ping-pongs
│   ├── RollbackGuard.kt         SharedPreferences flag for crash recovery
│   ├── MockState.kt             process-wide StateFlow<MockStatus> (service -> UI)
│   ├── MockPoint.kt, GeoMath.kt haversine, bearing, interpolation, metre offsets
├── routing/RoadRouter.kt  OSRM at routing.openstreetmap.de (car/bike/foot), polyline6 decode
├── search/PlaceSearch.kt  Nominatim search + "lat, lon" parsing (no network for coordinates)
└── ui/
    ├── main/MainScreen.kt     map + search bar + control panel, permissions, snackbars
    ├── main/MainViewModel.kt  mode, pin, waypoints, road path, speed, round trip, search
    ├── main/SearchBar.kt, SetupDialog.kt (Developer options guidance)
    ├── map/OsmMap.kt          osmdroid MapView in AndroidView; overlays redrawn on update
    └── theme/Theme.kt
```

### How mocking works

1. The user must enable Developer options and pick FakeGPS under **Select mock location
   app**. `MockLocationProvider.isSelectedMockApp()` checks the `OPSTR_MOCK_LOCATION`
   app op; the UI shows `SetupDialog` until it is set.
2. UI calls `MockLocationService.startPoint(...)` or `startRoute(...)`. The route is
   handed over through the in-memory `pendingRoute` companion field, not the Intent,
   because road routes can exceed the Binder size limit (service is in-process).
3. The service calls `startForeground` (type location; Android 14 requires the location
   runtime permission, failure is caught and reported), then `provider.start()`, which
   removes stale test providers, adds `gps` and `network` test providers, and enables
   fused mock mode.
4. Every second the tick computes the next `MockPoint` (jittered ±1 m for a static point,
   `RouteSimulator.advance(dt)` for a route, with dt clamped to 5 s and ±5 % speed noise)
   and pushes it to all providers. When a one-way route finishes, it keeps pushing the
   destination with speed 0 (`MockStatus.arrived = true`) until the user stops.
5. Control actions (`ACTION_PAUSE`, `ACTION_RESUME`, `ACTION_SET_SPEED`, `ACTION_STOP`)
   come from the UI or notification buttons.

### Rollback guarantees (do not break)

| Situation | Handling |
|---|---|
| Stop (UI or notification) | `shutdown()` -> `provider.stop()` removes providers, fused mock off |
| Push throws (mock app revoked) | tick catches, `shutdown(error)` |
| Service destroyed | `onDestroy()` -> `provider.stop()` (idempotent) |
| Process killed | service is `START_STICKY`; restart arrives with a null intent -> `forceReset()` + stop |
| Crash / force stop | `RollbackGuard` flag still set -> `FakeGpsApp.onCreate` calls `forceReset()` |
| Manual | "Reset GPS" button -> `MockLocationProvider.forceReset()` |

`RollbackGuard.markActive` is written with `commit()` (synchronous) right after the
providers start; `markInactive` after every clean stop.

## Gotchas

- `MainViewModel.onMapTap` ignores taps while `MockState` is running, so the plan on
  screen always matches what is being travelled. The map draws `status.mode` while running.
- Road routing runs on every waypoint change; `routingRequest` ensures only the newest
  request updates `path`/`routing`. Straight lines show at once as a fallback.
- osmdroid must be configured (user agent, cache under `cacheDir`) in `FakeGpsApp`
  before any `MapView` exists.
- `MockState` lives in memory: after the activity is recreated the ViewModel's waypoints
  are empty even if the service is still running a route.
- Android marks mock fixes (`Location.isMock()`); the app does not try to hide this.
- External services (send user data): `routing.openstreetmap.de`, `nominatim.openstreetmap.org`,
  OSM tile servers. Requests use the generic User-Agent `FakeGPS-Android`.

## Possible next work

- Import a route from a Google Maps share link and/or a GPX file (offered to the owner,
  not yet decided).
- Saved favourite places and routes.
- Restore the planned route in the UI after activity recreation while a route is running.
