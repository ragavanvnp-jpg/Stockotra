package com.example.domain.logic

import com.example.domain.model.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.*

data class GeofenceEvaluation(
    val status: GpsVerificationStatus,
    val distanceMeters: Double?
)

data class ShiftSummaryMetrics(
    val lateMinutes: Int,
    val earlyLeaveMinutes: Int,
    val breakMinutes: Int,
    val dutyMinutes: Int,
    val overtimeMinutes: Int
)

object AttendanceCalculator {
    val dubaiTimeZone: TimeZone = TimeZone.getTimeZone("Asia/Dubai")

    fun resolveTimeZone(timeZoneId: String?): TimeZone {
        val clean = timeZoneId?.trim()?.takeIf { it.isNotBlank() } ?: return dubaiTimeZone
        return try {
            TimeZone.getTimeZone(clean)
        } catch (_: Exception) {
            dubaiTimeZone
        }
    }

    fun formatDateYmd(epochMs: Long, timeZoneId: String? = null): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        fmt.timeZone = resolveTimeZone(timeZoneId)
        return fmt.format(Date(epochMs))
    }

    fun formatTimeHm(epochMs: Long, timeZoneId: String? = null): String {
        val fmt = SimpleDateFormat("HH:mm", Locale.US)
        fmt.timeZone = resolveTimeZone(timeZoneId)
        return fmt.format(Date(epochMs))
    }

    fun minuteOfDay(epochMs: Long, timeZoneId: String? = null): Int {
        val cal = Calendar.getInstance(resolveTimeZone(timeZoneId))
        cal.timeInMillis = epochMs
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    fun formatDubaiDateYmd(epochMs: Long): String = formatDateYmd(epochMs, null)

    fun formatDubaiTimeHm(epochMs: Long): String = formatTimeHm(epochMs, null)

    fun dubaiMinuteOfDay(epochMs: Long): Int = minuteOfDay(epochMs, null)

    fun isWeeklyOffOrHoliday(
        epochMs: Long,
        shift: ShiftConfigDoc?,
        policy: AttendancePolicyDoc?,
        timeZoneId: String? = null
    ): Boolean {
        val ymd = formatDateYmd(epochMs, timeZoneId)
        if (policy?.holidayDatesYmd?.contains(ymd) == true) return true
        val cal = Calendar.getInstance(resolveTimeZone(timeZoneId))
        cal.timeInMillis = epochMs
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        return shift?.weeklyOffDays?.contains(dow) == true
    }

    /**
     * Standard WGS-84 Haversine distance in meters.
     */
    fun calculateDistanceMeters(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double
    ): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2.0) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2).pow(2.0)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return r * c
    }

    fun evaluateGeofence(
        latitude: Double?,
        longitude: Double?,
        policy: AttendancePolicyDoc?
    ): GeofenceEvaluation {
        if (latitude == null || longitude == null) {
            return GeofenceEvaluation(GpsVerificationStatus.UNAVAILABLE_EXCEPTION, null)
        }
        if (policy == null || !policy.geofenceEnabled) {
            return GeofenceEvaluation(GpsVerificationStatus.VERIFIED, 0.0)
        }
        val dist = calculateDistanceMeters(latitude, longitude, policy.latitude, policy.longitude)
        val status = if (dist <= policy.radiusMeters) {
            GpsVerificationStatus.VERIFIED
        } else {
            GpsVerificationStatus.OUTSIDE_GEOFENCE
        }
        return GeofenceEvaluation(status, (dist * 10.0).roundToInt() / 10.0)
    }

    /**
     * Enforces valid daily sequence:
     * - No duplicate DUTY_IN while already clocked in without DUTY_OUT.
     * - No DUTY_OUT / BREAK_START / BREAK_END without an open DUTY_IN.
     * - No nested BREAK_START or BREAK_END without an active break.
     */
    fun validatePunchTransition(
        staffPunchesForShiftWindow: List<AttendancePunchDoc>,
        requested: PunchType
    ): Result<Unit> {
        val sorted = staffPunchesForShiftWindow.sortedBy { it.deviceCapturedEpochMs }
        val hasOpenDuty = sorted.count { it.punchType == PunchType.DUTY_IN.name } >
            sorted.count { it.punchType == PunchType.DUTY_OUT.name }
        val hasOpenBreak = sorted.count { it.punchType == PunchType.BREAK_START.name } >
            sorted.count { it.punchType == PunchType.BREAK_END.name }

        return when (requested) {
            PunchType.DUTY_IN -> {
                if (hasOpenDuty) {
                    Result.failure(IllegalStateException("Already punched IN. Punch Duty OUT before starting a new duty session."))
                } else {
                    Result.success(Unit)
                }
            }
            PunchType.DUTY_OUT -> {
                if (!hasOpenDuty) {
                    Result.failure(IllegalStateException("Cannot punch Duty OUT without an active Duty IN."))
                } else if (hasOpenBreak) {
                    Result.failure(IllegalStateException("Please end your active Break before punching Duty OUT."))
                } else {
                    Result.success(Unit)
                }
            }
            PunchType.BREAK_START -> {
                if (!hasOpenDuty) {
                    Result.failure(IllegalStateException("Punch Duty IN before starting a break."))
                } else if (hasOpenBreak) {
                    Result.failure(IllegalStateException("Break already in progress."))
                } else {
                    Result.success(Unit)
                }
            }
            PunchType.BREAK_END -> {
                if (!hasOpenBreak) {
                    Result.failure(IllegalStateException("No active break to end."))
                } else {
                    Result.success(Unit)
                }
            }
        }
    }

    fun calculateShiftMetrics(
        dutyInEpochMs: Long,
        dutyOutEpochMs: Long,
        breakMinutes: Int,
        shift: ShiftConfigDoc?
    ): ShiftSummaryMetrics {
        val grossMinutes = ((dutyOutEpochMs - dutyInEpochMs) / 60_000L).toInt().coerceAtLeast(0)
        val safeBreak = breakMinutes.coerceIn(0, grossMinutes)
        val netDutyMinutes = (grossMinutes - safeBreak).coerceAtLeast(0)

        if (shift == null) {
            return ShiftSummaryMetrics(
                lateMinutes = 0,
                earlyLeaveMinutes = 0,
                breakMinutes = safeBreak,
                dutyMinutes = netDutyMinutes,
                overtimeMinutes = (netDutyMinutes - 480).coerceAtLeast(0)
            )
        }

        val inMin = dubaiMinuteOfDay(dutyInEpochMs)
        val outMin = dubaiMinuteOfDay(dutyOutEpochMs)

        val scheduledStart = shift.startMinuteOfDay
        val scheduledEnd = if (shift.crossesMidnight) shift.endMinuteOfDay + 1440 else shift.endMinuteOfDay

        val adjustedIn = if (shift.crossesMidnight && inMin < 720 && scheduledStart >= 720) inMin + 1440 else inMin
        val adjustedOut = if (shift.crossesMidnight && outMin < scheduledStart) outMin + 1440 else outMin

        val rawLate = (adjustedIn - scheduledStart).coerceAtLeast(0)
        val lateMinutes = if (rawLate > shift.graceMinutes) rawLate else 0
        val earlyLeaveMinutes = (scheduledEnd - adjustedOut).coerceAtLeast(0)
        val overtimeMinutes = (netDutyMinutes - shift.overtimeThresholdMinutes).coerceAtLeast(0)

        return ShiftSummaryMetrics(
            lateMinutes = lateMinutes,
            earlyLeaveMinutes = earlyLeaveMinutes,
            breakMinutes = safeBreak,
            dutyMinutes = netDutyMinutes,
            overtimeMinutes = overtimeMinutes
        )
    }
}
