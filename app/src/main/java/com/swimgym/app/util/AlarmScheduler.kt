package com.swimgym.app.util

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.swimgym.app.data.repository.ScheduledBooking
import com.swimgym.app.data.repository.ScheduledBookingStatus
import com.swimgym.app.data.repository.SessionRepository
import com.swimgym.app.receiver.ScheduleSyncReceiver
import com.swimgym.app.receiver.ScheduledBookingReceiver
import com.swimgym.app.util.addDaysToSeconds

class AlarmScheduler(
    private val context: Context,
    private val sessionRepository: SessionRepository,
    private val nowMillisProvider: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val TAG = "AlarmScheduler"
        private const val SYNC_REQUEST_CODE = 0x7E57
        const val BOOKING_LEAD_MILLIS = 1000L
    }

    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    /**
     * Returns true if exact alarms should be used, based on both the user preference
     * and the system permission. On Android 12+ the permission must be granted AND
     * the user must have exact alarms enabled in settings.
     */
    private suspend fun isExactAlarmSupported(): Boolean {
        val exactAlarmEnabled = sessionRepository.getExactAlarmEnabled()
        if (!exactAlarmEnabled) {
            return false
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    suspend fun scheduleBooking(bookingId: Long, alarmTimeMillis: Long) {
        val nowMillis = nowMillisProvider()
        if (alarmTimeMillis <= nowMillis) {
            Log.d(TAG, "Firing booking alarm $bookingId immediately (alarmTime=$alarmTimeMillis <= now=$nowMillis)")
            fireImmediately(bookingId)
            return
        }

        val pendingIntent = createPendingIntent(bookingId)
        alarmManager.cancel(pendingIntent)

        val exactSupported = isExactAlarmSupported()

        if (exactSupported) {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                alarmTimeMillis,
                pendingIntent
            )
            Log.d(TAG, "Scheduled booking alarm $bookingId for ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(alarmTimeMillis)} (in ${alarmTimeMillis - nowMillis}ms, exact=true)")
        } else {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                alarmTimeMillis,
                pendingIntent
            )
            Log.d(TAG, "Scheduled booking alarm $bookingId for ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(alarmTimeMillis)} (in ${alarmTimeMillis - nowMillis}ms, exact=false)")
        }
    }

    private fun nextSyncTimeMillis(): Long {
        val now = nowMillisProvider()
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
        for (hour in listOf(9, 21)) {
            val cal = java.util.Calendar.getInstance()
            cal.set(java.util.Calendar.HOUR_OF_DAY, hour)
            cal.set(java.util.Calendar.MINUTE, 0)
            cal.set(java.util.Calendar.SECOND, 0)
            cal.set(java.util.Calendar.MILLISECOND, 0)
            if (cal.timeInMillis > now) {
                Log.d(TAG, "Next sync alarm at ${sdf.format(cal.timeInMillis)} (next ${if (hour == 9) "09:00" else "21:00"}, in ${cal.timeInMillis - now}ms)")
                return cal.timeInMillis
            }
        }
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 9)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
        Log.d(TAG, "Next sync alarm at ${sdf.format(cal.timeInMillis)} (tomorrow 09:00, in ${cal.timeInMillis - now}ms)")
        return cal.timeInMillis
    }

    fun cancelBooking(bookingId: Long) {
        Log.d(TAG, "Cancelling booking alarm $bookingId (reason=booking cancelled or completed)")
        val pendingIntent = createPendingIntent(bookingId)
        alarmManager.cancel(pendingIntent)
    }

    /**
     * Arms a one-shot alarm at the next 09:00 or 21:00 that fires
     * ScheduleSyncReceiver. The receiver re-arms it at the following slot,
     * giving two daily syncs.
     */
    suspend fun scheduleSyncAlarm() {
        val alarmTimeMillis = nextSyncTimeMillis()
        val pendingIntent = createSyncPendingIntent()
        val exactSupported = isExactAlarmSupported()

        if (exactSupported) {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                alarmTimeMillis,
                pendingIntent
            )
        } else {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                alarmTimeMillis,
                pendingIntent
            )
        }
        Log.d(TAG, "Sync alarm scheduled for ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(alarmTimeMillis)} (reason=daily schedule sync, exact=$exactSupported)")
    }

    /**
     * Re-arms the one-shot booking alarm for every ACTIVE scheduled booking.
     * The alarm fires 1 second after the booking window opens (7 days before
     * the class). Bookings whose window is already open fire immediately.
     */
    suspend fun rescheduleBookingAlarms(bookings: List<ScheduledBooking>) {
        bookings
            .filter { it.status == ScheduledBookingStatus.ACTIVE }
            .forEach { booking ->
                // A booking that is mid-retry already has a deadline. Reuse it while
                // it is in the future; if it has already passed (alarm dropped by
                // Doze/OEM, or a cold start), start a fresh backoff instead of firing
                // immediately, which would burn the retry budget in seconds.
                val deadline = booking.nextRetryAt
                val alarmTimeMillis = if (booking.retryCount > 0 && deadline != null) {
                    val deadlineMillis = deadline * 1000
                    if (deadlineMillis > nowMillisProvider()) deadlineMillis
                    else nowMillisProvider() + 15 * 60 * 1000L
                } else {
                    bookingAlarmTimeMillis(booking)
                }
                // An alarm time in the past means the booking window is already
                // open; scheduleBooking fires the booking immediately in that case.
                Log.d(TAG, "Rescheduling booking alarm ${booking.id} for ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(alarmTimeMillis)}")
                scheduleBooking(booking.id, alarmTimeMillis)
            }
    }

    /**
     * Alarm time (epoch millis) for a booking: 1 second after its booking
     * window opens, i.e. 7 local days before the next weekly occurrence.
     * The advance uses wall-clock lead (not raw epoch) so a DST transition
     * does not shift the alarm by an hour.
     *
     * When the window is already open the result is in the past and
     * [scheduleBooking] fires the booking immediately, which is intended:
     * spots should be grabbed as soon as the window opens.
     */
    fun bookingAlarmTimeMillis(booking: ScheduledBooking): Long {
        val nowSeconds = nowMillisProvider() / 1000
        var occurrence = booking.startTime
        while (wallClockDeltaSeconds(nowSeconds, occurrence) < 0) {
            occurrence = addDaysToSeconds(occurrence, 7)
        }
        return addDaysToSeconds(occurrence, -7) * 1000L + BOOKING_LEAD_MILLIS
    }

    private fun createSyncPendingIntent(): PendingIntent {
        val intent = Intent(context, ScheduleSyncReceiver::class.java)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, SYNC_REQUEST_CODE, intent, flags)
    }

    private fun createPendingIntent(bookingId: Long): PendingIntent {
        val intent = Intent(context, ScheduledBookingReceiver::class.java).apply {
            putExtra("booking_id", bookingId)
            // PendingIntent identity ignores extras and the request code is a
            // truncated Int, so two long ids could collide. The data URI is part
            // of the identity and keeps each booking's alarm distinct.
            data = android.net.Uri.parse("swimgym://booking/$bookingId")
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(
            context,
            bookingId.toInt(),
            intent,
            flags
        )
    }

    private fun fireImmediately(bookingId: Long) {
        Log.d(TAG, "Booking alarm $bookingId fired immediately (pendingIntent cancelled or alarm time already passed)")
        // Clear any previously armed alarm so a clock change cannot fire a duplicate.
        alarmManager.cancel(createPendingIntent(bookingId))
        val intent = Intent(context, ScheduledBookingReceiver::class.java).apply {
            putExtra("booking_id", bookingId)
            setPackage(context.packageName)
        }
        context.sendBroadcast(intent) // NOSONAR: explicit component + package scoped broadcast
    }
}
