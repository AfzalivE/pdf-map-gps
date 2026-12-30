# PDF Map GPS

A native Android app (Kotlin + Jetpack Compose) that lets you import any 2D PDF map (trail maps, parks, campuses, ski runs, event grounds, or site plans), calibrate it in the field by selecting where you are, and follow your live GPS position directly on the PDF.

## Screenshots

| Map Library | Calibrate ("I Am Here") | Live GPS Tracking | Calibration Fit & Residuals |
| :---: | :---: | :---: | :---: |
| ![Map Library](docs/screenshots/01_library.png) | ![Calibration Crosshair](docs/screenshots/02_calibrate_pick.png) | ![Live GPS Tracking](docs/screenshots/03_live_gps_tracking.png) | ![Calibration Sheet](docs/screenshots/04_calibration_sheet.png) |

## Features

- **Offline 2D PDF Map Viewer**: Import any PDF via Android's document picker (or open directly via *Open with → PDF Map GPS*). Maps are copied into local app storage and rendered at high resolution with smooth pinch-to-zoom, pan, double-tap zoom, and multi-page support.
- **Multi-Point "I Am Here" Calibration**:
  - **Point #1**: Align the precision crosshair reticle (or tap on the map) where you're standing and lock your live GPS fix.
  - **Walk & Point #2**: A live distance banner tracks how far you've moved from Point #1; once you reach another landmark, lock Point #2 to automatically solve map scale and North orientation.
  - **Point #3+ Refinement**: Add additional points anytime to reduce error via least-squares Procrustes **Similarity** (rigid) or optional **Affine** (skew-tolerant) fitting, with live per-point residual errors and RMSE in meters.
- **Live GPS Following**:
  - Pulsing blue position dot with true-to-scale GPS accuracy circle.
  - Compass-driven directional heading cone automatically rotated to match the solved map North orientation.
  - **Follow Me** camera lock, off-map edge pointer arrow, and optional live breadcrumb walking trail.
- **Built-In Sample Map & Demo Walk Mode**: Generate a vector sample park trail PDF and toggle *Demo Walk GPS* from the map menu to test calibration and live GPS tracking indoors or on an emulator.

## Architecture

- `com.pdfmapgps.geo` — Pure-Kotlin WGS84 local tangent-plane (ENU) projection ([`GeoProjection.kt`](app/src/main/java/com/pdfmapgps/geo/GeoProjection.kt)) and closed-form 2D similarity + 6-DOF affine georeferencing solver ([`MapCalibrator.kt`](app/src/main/java/com/pdfmapgps/geo/MapCalibrator.kt)).
- `com.pdfmapgps.data` — Offline map catalog & calibration persistence ([`MapRepository.kt`](app/src/main/java/com/pdfmapgps/data/MapRepository.kt)), thread-safe `PdfRenderer` wrapper ([`PdfPageRenderer.kt`](app/src/main/java/com/pdfmapgps/data/PdfPageRenderer.kt)), and vector sample PDF generator ([`SampleMapGenerator.kt`](app/src/main/java/com/pdfmapgps/data/SampleMapGenerator.kt)).
- `com.pdfmapgps.location` — `FusedLocationProviderClient` with automatic `LocationManager` fallback + simulated walk flow ([`LocationTracker.kt`](app/src/main/java/com/pdfmapgps/location/LocationTracker.kt)) and smoothed rotation-vector compass ([`CompassTracker.kt`](app/src/main/java/com/pdfmapgps/location/CompassTracker.kt)).
- `com.pdfmapgps.ui` — Jetpack Compose Material 3 screens (`LibraryScreen`, `MapScreen`, `PdfMapCanvas`, `CalibrationSheet`).

## Building & Testing

Requires JDK 17+ and Android SDK 35 (`ANDROID_HOME` configured).

```bash
# Run georeferencing unit tests
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.
