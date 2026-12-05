package com.example.core.hardware

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

data class GpsCaptureResult(
    val latitude: Double?,
    val longitude: Double?,
    val accuracyMeters: Float?,
    val capturedEpochMs: Long = System.currentTimeMillis(),
    val statusNote: String
)

object LocationHelper {
    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    suspend fun captureCurrentLocation(context: Context): GpsCaptureResult {
        if (!hasLocationPermission(context)) {
            return GpsCaptureResult(null, null, null, statusNote = "Location permission denied")
        }
        val client = LocationServices.getFusedLocationProviderClient(context)
        val fresh = withTimeoutOrNull(8000L) {
            suspendCancellableCoroutine { cont ->
                val cts = CancellationTokenSource()
                cont.invokeOnCancellation { cts.cancel() }
                client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                    .addOnSuccessListener { loc ->
                        if (cont.isActive) cont.resume(loc)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            }
        }
        if (fresh != null) {
            return GpsCaptureResult(
                latitude = fresh.latitude,
                longitude = fresh.longitude,
                accuracyMeters = fresh.accuracy,
                statusNote = "GPS fix acquired (+/- ${fresh.accuracy.toInt()}m)"
            )
        }
        val lastKnown = withTimeoutOrNull(3000L) {
            suspendCancellableCoroutine { cont ->
                client.lastLocation
                    .addOnSuccessListener { loc -> if (cont.isActive) cont.resume(loc) }
                    .addOnFailureListener { if (cont.isActive) cont.resume(null) }
            }
        }
        return if (lastKnown != null) {
            GpsCaptureResult(
                latitude = lastKnown.latitude,
                longitude = lastKnown.longitude,
                accuracyMeters = lastKnown.accuracy,
                statusNote = "Last known GPS fix (+/- ${lastKnown.accuracy.toInt()}m)"
            )
        } else {
            GpsCaptureResult(null, null, null, statusNote = "GPS signal unavailable on device")
        }
    }
}
