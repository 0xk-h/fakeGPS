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
- **Import a GPX file**: the route button opens any `.gpx` (from Strava, Komoot, OsmAnd,
  gpx.studio, …), or open/share a GPX file into FakeGPS. The track is followed exactly as
  recorded, at your chosen speed, and ends as a fixed point at its last point.
- **Import from Google Maps**: in Google Maps tap Share on directions or a place and pick
  FakeGPS, or paste the link into the search bar. Stops and the travel mode (car, bike,
  walk) come from the link; the road line is re-created with the free router, so it can
  differ slightly from Google's on some streets. A place becomes a single point. Small
  places (shops, restaurants) work too: their links carry only a name and Google's place ID,
  which FakeGPS turns into a position. If it can only find a nearby spot, it says the
  position is approximate so you can check the pin.
- **Search** place names, full addresses (even as Google writes them) or type coordinates
  like `12.9716, 77.5946`. Typos are tolerated, and places near you are listed first.
  Results marked *Near:* matched a shortened form of your text and may be close by rather
  than exact. Nothing found? In Google Maps, long-press the spot, copy the coordinates and
  paste them.
- **Safe rollback**: Stop hands location back to the real GPS straight away. In the app,
  Stop first asks you to type *confirm* (like GitHub's delete dialogs) so it is not pressed
  by accident; any text is accepted. The notification has no Stop button: tap it to open
  the app and stop from there.

## How rollback works

Turning the fake location off must leave other apps exactly as before:

| Situation | What happens |
|---|---|
| Stop button (in the app) | Test providers removed, fused mock mode off: real GPS resumes at once. |
| Process killed by the system | The service is sticky: Android restarts it about a second later, and it restores the real GPS instead of resuming. |
| App crash | Same as above: restored within about 2 seconds, without opening the app. |
| Force stop (Settings › Apps) | Android allows no restart, so the fake location stays until FakeGPS is opened again, which restores the real GPS at once. A phone restart also clears it. |
| FakeGPS deselected in Developer options while faking | Android refuses to remove the fake location without that permission. The app shows a warning and restores the real GPS as soon as FakeGPS is selected again and the app is opened. A phone restart also clears it. |
| Anything else | **Reset GPS** in the panel clears any leftover fake provider by hand. |

The app only changes location while its notification is showing.

## Setup on the phone

1. Install the APK (see *Build*).
2. Turn on Developer options: **Settings › About phone**, tap **Build number** 7 times.
3. **Settings › Developer options › Select mock location app** › **FakeGPS**.
4. Open FakeGPS, allow location (and notifications on Android 13+), pick a place or route, and press **Start**.

The app shows these steps itself if it is not yet the selected mock location app.

## Tested

On an Android 14 emulator (Pixel 6, Google APIs) with the emulator's real GPS set elsewhere:
Google Maps showed the fake point, then the real position again after Stop; a 3 km
road route ran at the chosen speed and held the destination; pause and resume
worked from the notification; and each failure case in the table above was checked.
`app/src/androidTest` automates the core checks.

## Build

Requires JDK 17 and the Android SDK (Android Studio Koala or newer works).

```sh
./gradlew testDebugUnitTest          # unit tests
./gradlew assembleDebug              # app/build/outputs/apk/debug/app-debug.apk
./gradlew connectedDebugAndroidTest  # device tests on a connected phone or emulator
```

Every push to `main` is built by GitHub Actions; the debug APK is attached to each run
as the `FakeGPS-debug-apk` artifact.

## Cost

Everything is free: no API keys, accounts or paid services. GPX files are read on the phone.
Google Maps links are read from the link itself (no Google API or key); routing, place
search and map tiles use free OpenStreetMap services (Nominatim and Photon for search).
One person using the app stays far inside every service's fair-use limits: the app only
contacts them when you search, plan a route or import a link, never while a fake location
runs, and spaces search requests at least a second apart.

## Limits

- Android flags mock fixes (`Location.isMock()`), so apps that check for mock locations
  can still detect them. FakeGPS does not try to hide this.
- Road routing and place search send the chosen points or search text to
  `routing.openstreetmap.de`, `nominatim.openstreetmap.org` and `photon.komoot.io`;
  importing a Google Maps link contacts `maps.app.goo.gl` to expand it and, for links
  without coordinates, `www.google.com` for the place's position. Turn off *Follow roads*
  and type coordinates to stay offline (map tiles still download from OpenStreetMap).
- Minimum Android 8.0 (API 26).

## Project layout

```
app/src/main/java/com/fakegps/app/
├── mock/       MockLocationProvider (test providers + fused), MockLocationService,
│               RouteSimulator, RollbackGuard, GeoMath, MockState
├── importing/  GpxParser, GoogleMapsLink (share links -> stops, travel mode)
├── routing/    RoadRouter (OSRM)
├── search/     PlaceSearch (Nominatim + Photon, shortened retries, coordinate parsing)
└── ui/         Compose screens, osmdroid map wrapper, theme
```
