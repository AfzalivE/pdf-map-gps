package com.pdfmapgps.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.pdfmapgps.data.SampleMapGenerator
import com.pdfmapgps.geo.LocalTangentProjection
import com.pdfmapgps.model.GpsFix
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Streams live GPS location fixes using FusedLocationProviderClient when Google Play Services
 * is available, falling back automatically to Android's LocationManager (GPS + Network).
 *
 * Also offers a simulated walking GPS loop for indoor/emulator testing.
 */
class LocationTracker(private val context: Context) {

    @SuppressLint("MissingPermission")
    fun liveLocationFlow(): Flow<GpsFix> = callbackFlow {
        val useFused = runCatching {
            GoogleApiAvailability.getInstance()
                .isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        }.getOrDefault(false)

        if (useFused) {
            val client = LocationServices.getFusedLocationProviderClient(context)
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
                .setMinUpdateIntervalMillis(500L)
                .setMinUpdateDistanceMeters(0.5f)
                .build()

            val callback = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    val loc = result.lastLocation ?: return
                    trySend(loc.toGpsFix())
                }
            }

            client.lastLocation.addOnSuccessListener { loc ->
                if (loc != null) trySend(loc.toGpsFix())
            }
            client.requestLocationUpdates(request, callback, Looper.getMainLooper())

            awaitClose {
                client.removeLocationUpdates(callback)
            }
        } else {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            if (lm == null) {
                close()
                return@callbackFlow
            }

            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    trySend(location.toGpsFix())
                }

                @Deprecated("Deprecated in Android API")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }

            val providers = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER
            ).filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }

            val lastKnown = providers
                .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }
            if (lastKnown != null) {
                trySend(lastKnown.toGpsFix())
            }

            providers.forEach { provider ->
                runCatching {
                    lm.requestLocationUpdates(provider, 1000L, 0.5f, listener, Looper.getMainLooper())
                }
            }

            awaitClose {
                runCatching { lm.removeUpdates(listener) }
            }
        }
    }

    /**
     * Emits a smooth walking loop so users can test calibration and live GPS following indoors
     * or in an emulator. When the active map already has 2+ calibration landmarks, walks a scenic
     * closed loop connecting those landmarks; otherwise walks a ~120m x 180m park loop.
     */
    fun simulatedWalkFlow(
        waypointsLatLon: List<com.pdfmapgps.model.LatLon> = emptyList(),
        originLat: Double = SampleMapGenerator.DEMO_ORIGIN_LAT,
        originLon: Double = SampleMapGenerator.DEMO_ORIGIN_LON
    ): Flow<GpsFix> = flow {
        val (projection, waypoints) = if (waypointsLatLon.size >= 2) {
            val cLat = waypointsLatLon.map { it.latitude }.average()
            val cLon = waypointsLatLon.map { it.longitude }.average()
            val proj = LocalTangentProjection(cLat, cLon)
            val enuPts = waypointsLatLon.map { ll ->
                val enu = proj.toEnu(ll)
                enu.eastMeters to enu.northMeters
            }
            proj to enuPts
        } else {
            val proj = LocalTangentProjection(originLat, originLon)
            val defaultLoop = listOf(
                -60.0 to -90.0, // Trailhead South
                -70.0 to -20.0, // West path
                -45.0 to 40.0,  // Meadow
                10.0 to 95.0,   // Ridge Lookout
                75.0 to 45.0,   // East descent
                55.0 to -30.0,  // Footbridge
                0.0 to -75.0    // Picnic Shelter
            )
            proj to defaultLoop
        }

        var segmentIdx = 0
        var t = 0.0
        val stepPerTick = 0.045 // ~22 ticks per segment

        while (true) {
            val start = waypoints[segmentIdx]
            val end = waypoints[(segmentIdx + 1) % waypoints.size]

            val east = start.first + (end.first - start.first) * t
            val north = start.second + (end.second - start.second) * t
            val dE = end.first - start.first
            val dN = end.second - start.second
            val bearingDeg = (((Math.toDegrees(atan2(dE, dN)) % 360.0) + 360.0) % 360.0).toFloat()

            val latLon = projection.fromEnu(east, north)
            emit(
                GpsFix(
                    latitude = latLon.latitude,
                    longitude = latLon.longitude,
                    accuracyMeters = 4.5f,
                    bearingDegrees = bearingDeg,
                    speedMetersPerSecond = 1.4f,
                    timestampMillis = System.currentTimeMillis(),
                    isSimulated = true
                )
            )

            delay(750L)
            t += stepPerTick
            if (t >= 1.0) {
                t -= 1.0
                segmentIdx = (segmentIdx + 1) % waypoints.size
            }
        }
    }

    private fun Location.toGpsFix(): GpsFix = GpsFix(
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = if (hasAccuracy()) accuracy else 15f,
        bearingDegrees = if (hasBearing()) bearing else null,
        speedMetersPerSecond = if (hasSpeed()) speed else null,
        timestampMillis = time.takeIf { it > 0 } ?: System.currentTimeMillis(),
        isSimulated = false
    )
}
