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

The owner's Mac (Apple M5 Pro, 24 GB) has JDK 17 and the Android SDK installed:

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@17 ANDROID_HOME=~/Library/Android/sdk
export PATH=$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH
./gradlew testDebugUnitTest                                       # JVM unit tests
./gradlew assembleDebug                                           # debug APK
ANDROID_SERIAL=emulator-5554 ./gradlew connectedDebugAndroidTest  # device tests on one emulator
```

No FakeGPS emulator is kept on the Mac (the AVDs there belong to other projects; leave
them alone). Create a temporary one when testing and delete it afterwards:
`avdmanager create avd -n FakeGPS_Test_1 -k "system-images;android-34;google_apis;arm64-v8a" -d pixel_6`
(the image is installed; add `hw.ramSize=3072`, `hw.cpu.ncore=4`, `hw.keyboard=yes` to its
`config.ini`), start it as a background task with
`emulator -avd FakeGPS_Test_1 -port 5554 -no-boot-anim -no-audio -no-snapshot`, and finish
with `adb -s emulator-5554 emu kill` and `avdmanager delete avd -n FakeGPS_Test_1`.
Set `ANDROID_SERIAL=emulator-5554`, or the connected tests run on every attached device.

Useful device checks:
- `adb emu geo fix <lon> <lat>` sets the emulator's real GPS (send it a few times while an
  app is listening).
- `adb shell dumpsys location` shows each provider, `[mock]` when a test provider is
  registered, and the last location every app gets.
- `adb shell appops set com.fakegps.app android:mock_location allow|deny` is what selecting
  or deselecting the mock location app in Developer options does.
- `adb shell am crash com.fakegps.app`, `adb shell am force-stop com.fakegps.app` and
  `adb root && adb shell kill -9 <pid>` reproduce the rollback cases.
- Google Maps is preinstalled on the image and shows which position apps really get.

GitHub Actions (`.github/workflows/android.yml`) also runs the unit tests and builds the
APK on every push to `main` (artifact `FakeGPS-debug-apk`). If anything fails, fix it in a
follow-up `fix:` commit.

## Releases

Release APKs are signed with the owner's key at `~/.android/fakegps-release.jks`; its
passwords are `FAKEGPS_*` entries in `~/.gradle/gradle.properties`. Neither is in the repo,
and every future release must use the same key or users cannot update in place.
To publish: bump `versionCode` and `versionName` in `app/build.gradle.kts` and commit, then
`./gradlew assembleRelease`, copy `app/build/outputs/apk/release/app-release.apk` to
`FakeGPS-vX.Y.Z.apk`, tag `vX.Y.Z`, and `gh release create vX.Y.Z <apk> --title "FakeGPS X.Y.Z"`
with release notes and the APK's SHA-256. Releases so far: v1.0.0, v1.1.0
(type-to-confirm Stop, no Stop in the notification), v1.2.0 (small places in links and
search). Test the release APK on an emulator,
including installing it over the previous release, before publishing.

## Architecture

```
app/src/main/java/com/fakegps/app/
├── FakeGpsApp.kt        Application: osmdroid config + RollbackGuard.recoverIfNeeded()
├── MainActivity.kt      Compose host only
├── mock/
│   ├── MockLocationProvider.kt  test providers (gps + network) + fused mock mode;
│   │                            start/push/stop, forceReset(), isSelectedMockApp()
│   ├── MockLocationService.kt   foreground service (type=location), 1 s tick loop,
│   │                            point + route modes, notification with Pause/Resume only
│   ├── RouteSimulator.kt        pure Kotlin: moves along a polyline by distance;
│   │                            one-way stops at destination, round trip ping-pongs
│   ├── RollbackGuard.kt         SharedPreferences flag for crash recovery
│   ├── MockState.kt             process-wide StateFlow<MockStatus> (service -> UI)
│   ├── MockPoint.kt, GeoMath.kt haversine, bearing, interpolation, metre offsets
├── importing/
│   ├── GpxParser.kt       SAX parser (trkpt > rtept > wpt), thins to 10,000 points, no XXE
│   ├── GoogleMapsLink.kt  extract/resolve (short links) / parse Google Maps URLs to stops
│   └── GooglePlaceId.kt   place IDs in links: S2 rough position, Google page lookup
├── routing/RoadRouter.kt  OSRM at routing.openstreetmap.de (car/bike/foot), polyline6 decode
├── search/PlaceSearch.kt  Nominatim + Photon merged, shortened retries, "lat, lon" parsing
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
   come from the UI or the notification's Pause/Resume button. The notification has
   no Stop action on purpose: stopping always goes through `StopConfirmDialog`, a
   GitHub-style "type confirm" dialog that accepts any non-empty text by design.

### Rollback guarantees (do not break)

| Situation | Handling |
|---|---|
| Stop (in-app button, behind StopConfirmDialog) | `shutdown()` -> `provider.stop()` removes providers, fused mock off |
| Push throws (mock app revoked) | tick catches, `shutdown(error)`; Android then refuses removal, so `stop()` returns false, the flag stays set and the UI shows a stuck warning; `recoverIfNeeded` retries on every app resume |
| Service destroyed | `onDestroy()` -> `provider.stop()` (idempotent) |
| Process killed | service is `START_STICKY`; restart arrives with a null intent -> `forceReset()` + stop |
| Crash | sticky restart as above (about 2 s, verified on emulator) |
| Force stop | no restart possible; flag still set -> `FakeGpsApp.onCreate` calls `forceReset()` on next launch |
| Manual | "Reset GPS" button -> `MockLocationProvider.forceReset()` |

`RollbackGuard.markActive` is written with `commit()` (synchronous) right after the
providers start. `RollbackGuard.onStopped(context, cleanedUp)` clears it only when every
provider was really removed; never clear it unconditionally.

## Gotchas

- `MainViewModel.onMapTap` ignores taps while `MockState` is running, so the plan on
  screen always matches what is being travelled. The map draws `status.mode` while running.
- Road routing runs on every waypoint change; `routingRequest` ensures only the newest
  request updates `path`/`routing`. Straight lines show at once as a fallback.
- osmdroid must be configured (user agent, cache under `cacheDir`) in `FakeGpsApp`
  before any `MapView` exists.
- Camera moves are centred in the visible gap between the search bar and the panel via
  `MapView.setMapCenterOffset`, set only when a `CameraRequest` runs so panel resizes
  never shift the map.
- Snackbars sit under the search bar on purpose: at the bottom they covered Start/Stop and
  swallowed taps.
- Never pass text containing a literal `%` through `String.format`/`.format()`; use string
  templates (this crashed the route progress text once).
- `MockState` lives in memory: after the activity is recreated the ViewModel's waypoints
  are empty even if the service is still running a route.
- Android marks mock fixes (`Location.isMock()`); the app does not try to hide this.
- External services (send user data): `routing.openstreetmap.de`, `nominatim.openstreetmap.org`,
  `photon.komoot.io`, OSM tile servers, and for links `maps.app.goo.gl` / `www.google.com`.
  Requests use the generic User-Agent `FakeGPS-Android`. Everything must stay free with no
  API key (owner's requirement; one user at a time). Nominatim allows 1 request/s:
  `PlaceSearch` spaces its calls 1.1 s apart; keep it that way.
- Search: `PlaceSearch.search(query, near)` asks Nominatim and Photon, merges (dedupe 50 m),
  lists places within 50 km of `near` first but otherwise keeps match order (a strict
  distance sort put "Chennai Beach" above "Marina Beach"). If nothing matches it retries
  `queryVariants` (name + area, name + city, street + area + city, area + city) and marks
  those results `approximate` (shown as "Near:").
- The emulator's real GPS starts in Mountain View; `adb emu geo fix` only takes effect while
  an app is listening (open Google Maps first), otherwise nearby ranking looks broken.

### Imports

- GPX: `MainViewModel.importGpx` -> `loadFixedRoute`; sets `importedName`, which locks the
  path (no re-routing, map taps ignored) until Clear/Undo. Entry points: the route panel's
  file button (`OpenDocument("*/*")`, Android labels GPX as octet-stream) and VIEW/SEND
  intents in `MainActivity`.
- Google Maps: `MainViewModel.importMapsLink` (search bar, or SEND text/plain from the share
  sheet). Current share links resolve to `/maps/dir/<names>/data=...!3d<lat>!4d<lon>...!3e<mode>`;
  older ones use `!1d<lon>!2d<lat>`. Both are parsed in order. `!3e`: 0 car, 1 bike, 2 walk.
  Google's road line is not in links; routes are re-created with OSRM. The resolved link is
  logged under tag `MainViewModel`, which helps when Google changes the format.
- Small places' share links have no coordinates, only name + address + place ID
  (`/maps/place/<name, address>/data=!4m2!3m1!1s0x…:0x…`). `MainViewModel.locate` tries:
  link coordinates; `GooglePlaceId.exactPosition` (Google's page data; answers only about
  half the time, never rely on it); `PlaceSearch` biased to the ID's S2 position, taking the
  match closest to it within 15 km (another branch of a chain may share the name); the S2
  position itself (shops within ~50 m, large areas km off), reported as approximate.
- Imports zoom with `CameraRequest(fit = points)`; OsmMap waits two frames so panel
  resizes from the mode switch are measured first.

## Possible next work

- Saved favourite places and routes.
- Restore the planned route in the UI after activity recreation while a route is running.
