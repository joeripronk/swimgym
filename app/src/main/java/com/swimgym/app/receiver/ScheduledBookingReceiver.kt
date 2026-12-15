package com.swimgym.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.swimgym.app.di.SwimGymAppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

class ScheduledBookingReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_RETRY_BOOKING = "com.swimgym.app.RETRY_BOOKING"
        const val ACTION_STOP_RETRY_BOOKING = "com.swimgym.app.STOP_RETRY_BOOKING"
        private const val TAG = "ScheduledBookingReceiver"
        // A goAsync() broadcast has about ten seconds before the system treats
        // it as an ANR, so the network round-trip is bounded below that.
        private const val WORK_TIMEOUT_MS = 9_000L
        private const val RETRY_AFTER_TIMEOUT_MS = 60_000L
    }

    override fun onReceive(context: Context, intent: Intent) {
        val bookingId = intent.getLongExtra("booking_id", -1L)
        if (bookingId == -1L) return

        val pendingResult = goAsync()
        val container = SwimGymAppContainer.getInstance()

        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                if (intent.action == ACTION_STOP_RETRY_BOOKING) {
                    val expectedStartTime = intent.getLongExtra("booking_start_time", -1L)
                        .takeIf { it != -1L }
                    withTimeout(WORK_TIMEOUT_MS) {
                        container.bookingScheduler.skipOccurrence(bookingId, expectedStartTime)
                    }
                } else {
                    withTimeout(WORK_TIMEOUT_MS) {
                        container.bookingScheduler.processSingleBooking(bookingId)
                    }
                }
            } catch (e: TimeoutCancellationException) {
                Log.w(TAG, "Booking action for $bookingId timed out; re-arming a short retry", e)
                // Do not lose the attempt until the next daily sync: re-arm a
                // one-off retry, the scheduler's retry state machine continues.
                runCatching {
                    container.alarmScheduler.scheduleBooking(
                        bookingId,
                        System.currentTimeMillis() + RETRY_AFTER_TIMEOUT_MS
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Booking action failed", e)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
