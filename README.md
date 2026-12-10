# FakeGPS

An Android app (Kotlin + Jetpack Compose) that replaces your phone's GPS position with
a fake one, either a fixed point or a route you travel along at a chosen speed. Apps
that read the location through Android's `LocationManager` or Google Play services'
fused provider receive the fake position.

## Features

- **Fake a single location**: tap the map (OpenStreetMap, no API key) or search a place, then press Start.
- **Travel a route**: switch to *Route*, tap to add stops, and the position moves along
  the path with realistic speed and bearing.
  - Follows real roads (Car / Bike / Foot) through the public OSRM servers, falling back
    to straight lines when offline.
  - Speed slider with Walk / Cycle / Car / Highway presets, changeable during the trip.
  - Round trip: turns around at each end and repeats, without teleporting.
  - Pause / resume from the app or the notification, with a progress bar.
- **Search** place names (Nominatim) or type coordinates like `12.9716, 77.5946`.
- **Safe rollback**: Stop hands location back to the real GPS straight away.

## How rollback works

Turning the fake location off must leave other apps exactly as before:

| Situation | What happens |
|---|---|
| Stop button / notification Stop | Test providers removed, fused mock mode off: real GPS resumes at once. |
| Mock app permission revoked in Developer options | Next update fails, the service stops itself and cleans up. |
| Process killed by the system | The service is sticky: Android restarts it, and it restores the real GPS instead of resuming. |
| Crash or force stop | A flag saved at start is still set; the next app launch removes the leftover providers. |
| Anything else | **Reset GPS** in the panel clears any leftover fake provider by hand. |

The app only changes location while its notification is showing.

## Setup on the phone

1. Install the APK (see *Build*).
2. Turn on Developer options: **Settings › About phone**, tap **Build number** 7 times.
3. **Settings › Developer options › Select mock location app** › **FakeGPS**.
4. Open FakeGPS, allow location (and notifications on Android 13+), pick a place or route, and press **Start**.

The app shows these steps itself if it is not yet the selected mock location app.

## Build

Requires JDK 17 and the Android SDK (Android Studio Koala or newer works).

```sh
./gradlew testDebugUnitTest   # unit tests
./gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
```

Every push to `main` is built by GitHub Actions; the debug APK is attached to each run
as the `FakeGPS-debug-apk` artifact.

## Limits

- Android flags mock fixes (`Location.isMock()`), so apps that check for mock locations
  can still detect them. FakeGPS does not try to hide this.
- Road routing and place search send the chosen points or search text to
  `routing.openstreetmap.de` and `nominatim.openstreetmap.org`. Turn off *Follow roads*
  and type coordinates to stay offline (map tiles still download from OpenStreetMap).
- Minimum Android 8.0 (API 26).

## Project layout

```
app/src/main/java/com/fakegps/app/
├── mock/       MockLocationProvider (test providers + fused), MockLocationService,
│               RouteSimulator, RollbackGuard, GeoMath, MockState
├── routing/    RoadRouter (OSRM)
├── search/     PlaceSearch (Nominatim + coordinate parsing)
└── ui/         Compose screens, osmdroid map wrapper, theme
```
