package com.swimgym.app.data.repository

import android.content.Context
import com.swimgym.app.data.local.SwimGymDao
import com.swimgym.app.data.local.entity.TrainingEntity
import com.swimgym.app.data.api.VirtuagymApiClient
import com.swimgym.app.util.AlarmScheduler
import com.swimgym.app.util.BookingNotificationManager
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.FormBody
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import io.mockk.slot

class BookingSchedulerTest {

    private lateinit var scheduler: BookingSchedulerImpl
    private lateinit var context: Context
    private lateinit var testScope: TestScope

    private lateinit var notificationManager: BookingNotificationManager
    private lateinit var calendarService: CalendarService
    private lateinit var sessionRepository: SessionRepository
    private lateinit var apiClient: FakeVirtuagymApiClient
    private lateinit var dao: SwimGymDao
    private lateinit var scheduledBookingRepo: ScheduledBookingRepository
    private lateinit var alarmScheduler: AlarmScheduler

    @Before
    fun setUp() {
        context = mockk(relaxUnitFun = true)
        notificationManager = mockk(relaxUnitFun = true)
        calendarService = mockk(relaxUnitFun = true)
        sessionRepository = mockk(relaxUnitFun = true)
        apiClient = FakeVirtuagymApiClient()
        dao = mockk(relaxUnitFun = true)
        scheduledBookingRepo = mockk(relaxUnitFun = true)
        alarmScheduler = mockk(relaxUnitFun = true)
        every { alarmScheduler.bookingAlarmTimeMillis(any()) } returns 0L
        scheduler = BookingSchedulerImpl(
            dao = dao,
            scheduledBookingRepo = scheduledBookingRepo,
            notificationManager = notificationManager,
            alarmScheduler = alarmScheduler,
            apiClient = apiClient,
            context = context,
            calendarService = calendarService,
            sessionRepository = sessionRepository
        )
        testScope = TestScope(UnconfinedTestDispatcher())
        mockkObject(com.swimgym.app.util.PermissionHelper)
        every { com.swimgym.app.util.PermissionHelper.hasCalendarReadPermission(any()) } returns true
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    private class FakeVirtuagymApiClient : VirtuagymApiClient {
        var htmlToReturn: Document = Jsoup.parse("")
        var bookResult: Result<Unit> = Result.success(Unit)
        var bookTrainingCalled = false

        override suspend fun fetchHtml(url: String): Document = htmlToReturn
        override suspend fun fetchPage(url: String): String = ""
        override suspend fun postBooking(url: String, body: FormBody): Response = throw UnsupportedOperationException()
        override suspend fun postCancel(url: String, body: FormBody): Response = throw UnsupportedOperationException()
        override suspend fun bookTraining(training: TrainingEntity): Result<Unit> {
            bookTrainingCalled = true
            return bookResult
        }
        override suspend fun cancelTraining(training: TrainingEntity): Result<Unit> = bookResult
        override fun isLoggedIn(): Boolean = true
    }

    private fun createTraining(id: String, title: String, startTime: Long): TrainingEntity {
        return TrainingEntity(
            id = id,
            title = title,
            instructor = "John",
            instructorLink = "",
            startTime = startTime,
            endTime = startTime + 3600,
            location = "SwimGym",
            spotsAvailable = 5,
            isJoined = false,
            isFull = false,
            classTime = "18:00-19:00",
            classDate = "19-09-2025",
            imageUrl = "",
            description = "",
            cost = "",
            totalSpots = 10,
            cancelPolicy = "",
            eventId = "",
            calendarId = ""
        )
    }

    private fun invokeFindCalendarConflict(
        startSeconds: Long,
        endSeconds: Long,
        excludeEventId: String?,
        excludeTitle: String
    ): List<CalendarEventInfo> {
        var asyncResult: List<CalendarEventInfo>? = null
        val method = BookingSchedulerImpl::class.java.declaredMethods.first { it.name == "findCalendarConflict" }
        method.isAccessible = true
        val continuation = object : Continuation<List<CalendarEventInfo>> {
            override val context: CoroutineContext = EmptyCoroutineContext
            override fun resumeWith(result: Result<List<CalendarEventInfo>>) {
                asyncResult = result.getOrThrow()
            }
        }
        @Suppress("UNCHECKED_CAST")
        val returned = method.invoke(scheduler, startSeconds, endSeconds, excludeEventId, excludeTitle, continuation)
        return if (returned === COROUTINE_SUSPENDED) {
            checkNotNull(asyncResult)
        } else {
            returned as List<CalendarEventInfo>
        }
    }

    private fun trainingDetailsDocument(title: String, spots: String = "3/10"): Document {
        return Jsoup.parse(
            """
            <div>
              <div class="event-details-icons">
                <div class="event-details-icon"><div class="icon-text">info</div></div>
              </div>
              <div class="event-details-icons">
                <div class="event-details-icon"><div class="icon-text">info</div></div>
                <div class="event-details-icon"><div class="icon-text">info</div></div>
                <div class="event-details-icon"><div class="icon-text">info</div><div class="icon-text">$spots</div></div>
              </div>
              <div class="modal-title-replacement">$title</div>
            </div>
            """.trimIndent()
        )
    }

    @Test
    fun `findCalendarConflict returns conflicts from calendar`() = testScope.runTest {
        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns true
        val conflict = CalendarEventInfo(id = 5, title = "Work meeting", startMillis = 1000, endMillis = 2000)
        coEvery { calendarService.findConflictingEvents(any(), any(), any(), any()) } returns listOf(conflict)
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400

        val result = invokeFindCalendarConflict(startTime, startTime + 3600, null, "Laps Swimming")

        assertEquals(listOf(conflict), result)
    }

    @Test
    fun `findCalendarConflict returns empty when feature disabled`() = testScope.runTest {
        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns false
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400

        val result = invokeFindCalendarConflict(startTime, startTime + 3600, null, "Laps Swimming")

        assertTrue(result.isEmpty())
        coVerify(exactly = 0) { calendarService.findConflictingEvents(any(), any(), any(), any()) }
    }

    @Test
    fun `findCalendarConflict uses one hour buffer before and after window`() = testScope.runTest {
        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns true
        coEvery { calendarService.findConflictingEvents(any(), any(), any(), any()) } returns emptyList()
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val endTime = startTime + 3600

        invokeFindCalendarConflict(startTime, endTime, null, "Laps Swimming")

        coVerify {
            calendarService.findConflictingEvents(
                (startTime - 3600) * 1000,
                (endTime + 3600) * 1000,
                null,
                "Laps Swimming"
            )
        }
    }

    @Test
    fun `findCalendarConflict excludes own calendar event id`() = testScope.runTest {
        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns true
        coEvery { calendarService.findConflictingEvents(any(), any(), any(), any()) } returns emptyList()
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400

        invokeFindCalendarConflict(startTime, startTime + 3600, "42", "Laps Swimming")

        coVerify { calendarService.findConflictingEvents(any(), any(), "42", "Laps Swimming") }
    }

    @Test
    fun `simulateBooking returns Ok when class available and no conflict`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val booking = ScheduledBooking(id = 1L, trainingId = "t1", className = "Laps Swimming", startTime = startTime)
        val training = createTraining("t1", "Laps Swimming", startTime)

        coEvery { dao.getAllTrainingsList() } returns listOf(training)
        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns true
        coEvery { calendarService.findConflictingEvents(any(), any(), any(), any()) } returns emptyList()

        val result = scheduler.simulateBooking(booking)

        assertTrue(result is DryRunResult.Ok)
        assertEquals("t1", (result as DryRunResult.Ok).training.id)
        assertTrue(result.bookable)
    }

    @Test
    fun `simulateBooking returns Ok with bookable false when window not open`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 10 * 86400
        val booking = ScheduledBooking(id = 1L, trainingId = "t1", className = "Laps Swimming", startTime = startTime)
        val training = createTraining("t1", "Laps Swimming", startTime)

        coEvery { dao.getAllTrainingsList() } returns listOf(training)
        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns true
        coEvery { calendarService.findConflictingEvents(any(), any(), any(), any()) } returns emptyList()

        val result = scheduler.simulateBooking(booking)

        assertTrue(result is DryRunResult.Ok)
        assertFalse((result as DryRunResult.Ok).bookable)
    }

    @Test
    fun `simulateBooking returns Renamed when class title changed`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 10 * 86400
        val booking = ScheduledBooking(id = 1L, trainingId = "t1", className = "Laps Swimming", startTime = startTime)
        val training = createTraining("t1", "Advanced Laps", startTime)

        coEvery { dao.getAllTrainingsList() } returns listOf(training)

        val result = scheduler.simulateBooking(booking)

        assertTrue(result is DryRunResult.Renamed)
        assertEquals("Advanced Laps", (result as DryRunResult.Renamed).newName)
    }

    @Test
    fun `simulateBooking matches class id when two classes share a start time`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 10 * 86400
        val booking = ScheduledBooking(id = 1L, trainingId = "t2", className = "Second Class", startTime = startTime)

        coEvery { dao.getAllTrainingsList() } returns listOf(
            createTraining("t1", "First Class", startTime),
            createTraining("t2", "Second Class", startTime)
        )
        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns true
        coEvery { calendarService.findConflictingEvents(any(), any(), any(), any()) } returns emptyList()

        val result = scheduler.simulateBooking(booking)

        assertTrue(result is DryRunResult.Ok)
        assertEquals("t2", (result as DryRunResult.Ok).training.id)
    }

    @Test
    fun `simulateBooking returns NotAvailable when class not in schedule`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 10 * 86400
        val booking = ScheduledBooking(id = 1L, trainingId = "t1", className = "Laps Swimming", startTime = startTime)

        coEvery { dao.getAllTrainingsList() } returns emptyList()

        val result = scheduler.simulateBooking(booking)

        assertTrue(result is DryRunResult.NotAvailable)
    }

    @Test
    fun `simulateBooking returns Conflict when calendar event overlaps`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 10 * 86400
        val booking = ScheduledBooking(id = 1L, trainingId = "t1", className = "Laps Swimming", startTime = startTime)
        val training = createTraining("t1", "Laps Swimming", startTime)
        val conflict = CalendarEventInfo(
            id = 5,
            title = "Work meeting",
            startMillis = startTime * 1000,
            endMillis = (startTime + 3600) * 1000
        )

        coEvery { dao.getAllTrainingsList() } returns listOf(training)
        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns true
        coEvery { calendarService.findConflictingEvents(any(), any(), any(), any()) } returns listOf(conflict)

        val result = scheduler.simulateBooking(booking)

        assertTrue(result is DryRunResult.Conflict)
        assertEquals("Work meeting", (result as DryRunResult.Conflict).conflictTitle)
        assertFalse(result.bookable)
    }

    @Test
    fun `processSingleBooking books despite calendar conflict`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val booking = ScheduledBooking(id = 1L, trainingId = "t1", className = "Laps Swimming", startTime = startTime)
        val training = createTraining("t1", "Laps Swimming", startTime)
        val conflict = CalendarEventInfo(
            id = 5,
            title = "Work meeting",
            startMillis = startTime * 1000,
            endMillis = (startTime + 3600) * 1000
        )

        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns true
        coEvery { scheduledBookingRepo.getBooking(1L) } returns booking
        coEvery { dao.getAllTrainingsList() } returns listOf(training)
        apiClient.htmlToReturn = trainingDetailsDocument("Laps Swimming")
        coEvery { calendarService.findConflictingEvents(any(), any(), any(), any()) } returns listOf(conflict)
        apiClient.bookResult = Result.success(Unit)

        val result = scheduler.processSingleBooking(1L)

        assertTrue(result)
        assertTrue(apiClient.bookTrainingCalled)
        verify(exactly = 0) { notificationManager.showScheduledBookingConflictWarning(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `processSingleBooking books when no calendar conflict`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val booking = ScheduledBooking(id = 1L, trainingId = "t1", className = "Laps Swimming", startTime = startTime)
        val training = createTraining("t1", "Laps Swimming", startTime)

        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns true
        coEvery { scheduledBookingRepo.getBooking(1L) } returns booking
        coEvery { dao.getAllTrainingsList() } returns listOf(training)
        apiClient.htmlToReturn = trainingDetailsDocument("Laps Swimming")
        coEvery { calendarService.findConflictingEvents(any(), any(), any(), any()) } returns emptyList()
        apiClient.bookResult = Result.success(Unit)

        val result = scheduler.processSingleBooking(1L)

        assertTrue(result)
        assertTrue(apiClient.bookTrainingCalled)
        verify { notificationManager.dismissRetryNotification(1L) }
        verify(exactly = 0) { notificationManager.showScheduledBookingConflictWarning(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `checkCalendarConflicts warns when scheduled booking more than 7 days in future collides`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 10 * 86400
        val booking = ScheduledBooking(
            id = 1L,
            trainingId = "t1",
            className = "Laps Swimming",
            startTime = startTime,
            instructor = "John"
        )
        val training = createTraining("t1", "Laps Swimming", startTime)
        val conflict = CalendarEventInfo(
            id = 5,
            title = "Work meeting",
            startMillis = startTime * 1000,
            endMillis = (startTime + 3600) * 1000
        )

        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns true
        coEvery { scheduledBookingRepo.getAllBookings() } returns listOf(booking)
        coEvery { dao.getAllTrainingsList() } returns listOf(training)
        coEvery { calendarService.findConflictingEvents(any(), any(), any(), any()) } returns listOf(conflict)
        coEvery { sessionRepository.getConflictNotifiedIds() } returns emptySet()

        scheduler.checkCalendarConflicts()

        verify {
            notificationManager.showScheduledBookingConflictWarning(
                1L,
                "Laps Swimming",
                training.classDate,
                training.classTime,
                "John",
                "Work meeting"
            )
        }
        coVerify { sessionRepository.saveConflictNotifiedIds(setOf("c-1-${startTime / (7 * 86400)}")) }
    }

    @Test
    fun `checkCalendarConflicts does not warn when booking within 7 days`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val booking = ScheduledBooking(
            id = 1L,
            trainingId = "t1",
            className = "Laps Swimming",
            startTime = startTime,
            instructor = "John"
        )
        val training = createTraining("t1", "Laps Swimming", startTime)

        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns true
        coEvery { scheduledBookingRepo.getAllBookings() } returns listOf(booking)
        coEvery { dao.getAllTrainingsList() } returns listOf(training)
        coEvery { calendarService.findConflictingEvents(any(), any(), any(), any()) } returns listOf(
            CalendarEventInfo(id = 5, title = "Work meeting", startMillis = startTime * 1000, endMillis = (startTime + 3600) * 1000)
        )
        coEvery { sessionRepository.getConflictNotifiedIds() } returns emptySet()

        scheduler.checkCalendarConflicts()

        coVerify(exactly = 0) { calendarService.findConflictingEvents(any(), any(), any(), any()) }
        verify(exactly = 0) { notificationManager.showScheduledBookingConflictWarning(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `checkCalendarConflicts does not re-notify already notified bookings`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 10 * 86400
        val booking = ScheduledBooking(
            id = 1L,
            trainingId = "t1",
            className = "Laps Swimming",
            startTime = startTime,
            instructor = "John"
        )
        val training = createTraining("t1", "Laps Swimming", startTime)

        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns true
        coEvery { scheduledBookingRepo.getAllBookings() } returns listOf(booking)
        coEvery { dao.getAllTrainingsList() } returns listOf(training)
        coEvery { calendarService.findConflictingEvents(any(), any(), any(), any()) } returns listOf(
            CalendarEventInfo(id = 5, title = "Work meeting", startMillis = startTime * 1000, endMillis = (startTime + 3600) * 1000)
        )
        coEvery { sessionRepository.getConflictNotifiedIds() } returns setOf("c-1-${startTime / (7 * 86400)}")

        scheduler.checkCalendarConflicts()

        verify(exactly = 0) { notificationManager.showScheduledBookingConflictWarning(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `checkCalendarConflicts notifies when scheduled booking not available`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 10 * 86400
        val booking = ScheduledBooking(
            id = 1L,
            trainingId = "t1",
            className = "Laps Swimming",
            startTime = startTime,
            instructor = "John"
        )

        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns true
        coEvery { scheduledBookingRepo.getAllBookings() } returns listOf(booking)
        coEvery { dao.getAllTrainingsList() } returns emptyList()
        coEvery { sessionRepository.getConflictNotifiedIds() } returns emptySet()

        scheduler.checkCalendarConflicts()

        verify { notificationManager.showScheduledBookingNotAvailable(1L, "Laps Swimming", "no cached trainings") }
        coVerify { sessionRepository.saveConflictNotifiedIds(setOf("na-1-${startTime / (7 * 86400)}")) }
    }

    @Test
    fun `failure reasons are classified from errors`() {
        assertEquals(RetryFailureReason.CLASS_FULL, RetryFailureReason.from(Exception("Booking was not confirmed")))
        assertEquals(RetryFailureReason.CLASS_FULL, RetryFailureReason.from(Exception("class full")))
        assertEquals(RetryFailureReason.AUTH_FAILED, RetryFailureReason.from(Exception("you are logged out")))
        assertEquals(RetryFailureReason.AUTH_FAILED, RetryFailureReason.from(Exception("not logged in")))
        assertEquals(RetryFailureReason.SERVICE_DOWN, RetryFailureReason.from(Exception("Booking failed: 503")))
        assertEquals(RetryFailureReason.SERVICE_DOWN, RetryFailureReason.from(Exception("failed to fetch data")))
        assertEquals(RetryFailureReason.CONNECTION_ERROR, RetryFailureReason.from(java.io.IOException("timeout")))
        assertEquals(RetryFailureReason.UNKNOWN, RetryFailureReason.from(Exception("boom")))
    }

    @Test
    fun `failed automatic booking records reason and shows it in the retry notification`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val booking = ScheduledBooking(id = 7L, trainingId = "t1", className = "Laps Swimming", startTime = startTime)
        val training = createTraining("t1", "Laps Swimming", startTime)

        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns false
        coEvery { scheduledBookingRepo.getBooking(7L) } returns booking
        coEvery { dao.getAllTrainingsList() } returns listOf(training)
        coEvery { dao.getTrainingById("t1") } returns null
        apiClient.htmlToReturn = trainingDetailsDocument("Laps Swimming")
        apiClient.bookResult = Result.failure(Exception("Booking failed: 503"))

        val result = scheduler.processSingleBooking(7L)

        assertFalse(result)
        coVerify { scheduledBookingRepo.recordRetryFailure(7L, 1, RetryFailureReason.SERVICE_DOWN) }
        verify {
            notificationManager.showBookingRetry(
                bookingId = 7L,
                startTime = startTime,
                trainingName = "Laps Swimming",
                classDate = "",
                classTime = "",
                instructor = "",
                reason = RetryFailureReason.SERVICE_DOWN,
                retryCount = 1,
                maxRetries = BookingSchedulerImpl.MAX_RETRIES
            )
        }
    }

    @Test
    fun `retries stop automatically after the retry limit and schedule next occurrence`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val booking = ScheduledBooking(
            id = 7L,
            trainingId = "t1",
            className = "Laps Swimming",
            startTime = startTime,
            retryCount = BookingSchedulerImpl.MAX_RETRIES - 1
        )
        val training = createTraining("t1", "Laps Swimming", startTime)

        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns false
        coEvery { scheduledBookingRepo.getBooking(7L) } returns booking
        coEvery { dao.getAllTrainingsList() } returns listOf(training)
        coEvery { dao.getTrainingById("t1") } returns null
        every { alarmScheduler.bookingAlarmTimeMillis(any()) } returns 1234L
        apiClient.htmlToReturn = trainingDetailsDocument("Laps Swimming")
        apiClient.bookResult = Result.failure(Exception("Booking was not confirmed"))

        val result = scheduler.processSingleBooking(7L)

        assertFalse(result)
        val nextStart = scheduler.nextOccurrence(com.swimgym.app.util.addDaysToSeconds(startTime, 7), now)
        coVerify { scheduledBookingRepo.recordRetryFailure(7L, BookingSchedulerImpl.MAX_RETRIES, RetryFailureReason.CLASS_FULL) }
        coVerify { scheduledBookingRepo.skipOccurrence(7L, nextStart) }
        coVerify(exactly = 0) { alarmScheduler.cancelBooking(7L) }
        coVerify { alarmScheduler.scheduleBooking(7L, 1234L) }
        verify {
            notificationManager.showBookingSkipped(
                7L,
                "Laps Swimming",
                RetryFailureReason.CLASS_FULL,
                BookingSchedulerImpl.MAX_RETRIES
            )
        }
    }

    @Test
    fun `processSingleBooking re-arms the alarm when the booking window is not open`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 10 * 86400
        val booking = ScheduledBooking(
            id = 7L,
            trainingId = "t1",
            className = "Laps Swimming",
            startTime = startTime
        )

        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns false
        coEvery { scheduledBookingRepo.getBooking(7L) } returns booking
        coEvery { dao.getAllTrainingsList() } returns listOf(createTraining("t1", "Laps Swimming", startTime))

        val result = scheduler.processSingleBooking(7L)

        assertFalse(result)
        assertFalse(apiClient.bookTrainingCalled)
        coVerify(exactly = 0) { scheduledBookingRepo.recordRetryFailure(any(), any(), any()) }
        val expected = com.swimgym.app.util.addDaysToSeconds(startTime, -7) * 1000L +
            com.swimgym.app.util.AlarmScheduler.BOOKING_LEAD_MILLIS
        coVerify { alarmScheduler.scheduleBooking(7L, expected) }
    }

    @Test
    fun `skipOccurrence clears retry state and schedules next occurrence`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val booking = ScheduledBooking(
            id = 7L,
            trainingId = "t1",
            className = "Laps Swimming",
            startTime = startTime,
            retryCount = 2,
            lastFailureReason = RetryFailureReason.CLASS_FULL
        )
        coEvery { scheduledBookingRepo.getBooking(7L) } returns booking
        every { alarmScheduler.bookingAlarmTimeMillis(any()) } returns 1234L

        scheduler.skipOccurrence(7L)

        val nextStart = scheduler.nextOccurrence(com.swimgym.app.util.addDaysToSeconds(startTime, 7), now)
        coVerify { scheduledBookingRepo.skipOccurrence(7L, nextStart) }
        coVerify(exactly = 0) { alarmScheduler.cancelBooking(7L) }
        verify { notificationManager.dismissRetryNotification(7L) }
        val bookingSlot = io.mockk.slot<ScheduledBooking>()
        verify { alarmScheduler.bookingAlarmTimeMillis(capture(bookingSlot)) }
        coVerify { alarmScheduler.scheduleBooking(7L, 1234L) }
        assertEquals(nextStart, bookingSlot.captured.startTime)
        assertEquals(0, bookingSlot.captured.retryCount)
        assertNull(bookingSlot.captured.lastFailureReason)
    }

    @Test
    fun `skipOccurrence ignores a stale action for an already-advanced occurrence`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val booking = ScheduledBooking(
            id = 7L,
            trainingId = "t1",
            className = "Laps Swimming",
            startTime = startTime,
            retryCount = 2,
            lastFailureReason = RetryFailureReason.CLASS_FULL
        )
        coEvery { scheduledBookingRepo.getBooking(7L) } returns booking

        scheduler.skipOccurrence(7L, expectedStartTime = startTime - 7 * 86400)

        coVerify(exactly = 0) { scheduledBookingRepo.skipOccurrence(any(), any()) }
        verify(exactly = 0) { notificationManager.dismissRetryNotification(any()) }
        coVerify(exactly = 0) { alarmScheduler.scheduleBooking(any(), any()) }
    }

    @Test
    fun `skipOccurrence ignores a booking that is no longer retrying`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val booking = ScheduledBooking(
            id = 7L,
            trainingId = "t1",
            className = "Laps Swimming",
            startTime = startTime,
            retryCount = 0
        )
        coEvery { scheduledBookingRepo.getBooking(7L) } returns booking

        scheduler.skipOccurrence(7L)

        coVerify(exactly = 0) { scheduledBookingRepo.skipOccurrence(any(), any()) }
        coVerify(exactly = 0) { alarmScheduler.scheduleBooking(any(), any()) }
    }

    @Test
    fun `sync records a failure and schedules a retry for a booking that was not already retrying`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val booking = ScheduledBooking(id = 8L, trainingId = "t1", className = "Laps Swimming", startTime = startTime)
        val training = createTraining("t1", "Laps Swimming", startTime)

        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns false
        coEvery { scheduledBookingRepo.getAllBookings() } returns listOf(booking)
        coEvery { scheduledBookingRepo.getBooking(8L) } returns booking
        coEvery { dao.getAllTrainingsList() } returns listOf(training)
        coEvery { dao.getTrainingById("t1") } returns null
        apiClient.htmlToReturn = trainingDetailsDocument("Laps Swimming")
        apiClient.bookResult = Result.failure(Exception("boom"))

        scheduler.checkBookings()

        coVerify { scheduledBookingRepo.recordRetryFailure(8L, 1, RetryFailureReason.UNKNOWN) }
        coVerify(exactly = 1) { alarmScheduler.scheduleBooking(8L, any()) }
    }

    @Test
    fun `sync skips bookings that are already retrying`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val booking = ScheduledBooking(
            id = 9L,
            trainingId = "t1",
            className = "Laps Swimming",
            startTime = startTime,
            retryCount = 3,
            lastFailureReason = RetryFailureReason.CLASS_FULL,
            nextRetryAt = now + 900
        )

        coEvery { scheduledBookingRepo.getAllBookings() } returns listOf(booking)
        coEvery { scheduledBookingRepo.getBooking(9L) } returns booking

        scheduler.checkBookings()

        coVerify(exactly = 0) { dao.getAllTrainingsList() }
        assertFalse(apiClient.bookTrainingCalled)
    }

    @Test
    fun `sync recovers a retry whose deadline has passed`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val booking = ScheduledBooking(
            id = 12L,
            trainingId = "t1",
            className = "Laps Swimming",
            startTime = startTime,
            retryCount = 2,
            lastFailureReason = RetryFailureReason.CLASS_FULL,
            nextRetryAt = now - 60
        )
        val training = createTraining("t1", "Laps Swimming", startTime)

        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns false
        coEvery { scheduledBookingRepo.getAllBookings() } returns listOf(booking)
        coEvery { scheduledBookingRepo.getBooking(12L) } returns booking
        coEvery { dao.getAllTrainingsList() } returns listOf(training)
        coEvery { dao.getTrainingById("t1") } returns null
        apiClient.htmlToReturn = trainingDetailsDocument("Laps Swimming")
        apiClient.bookResult = Result.failure(Exception("boom"))

        scheduler.checkBookings()

        coVerify { scheduledBookingRepo.recordRetryFailure(12L, 3, RetryFailureReason.UNKNOWN) }
        coVerify { scheduledBookingRepo.setNextRetryAt(12L, any()) }
        coVerify(exactly = 1) { alarmScheduler.scheduleBooking(12L, any()) }
    }

    @Test
    fun `sync skips a retry whose deadline is still in the future`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val booking = ScheduledBooking(
            id = 13L,
            trainingId = "t1",
            className = "Laps Swimming",
            startTime = startTime,
            retryCount = 2,
            lastFailureReason = RetryFailureReason.CLASS_FULL,
            nextRetryAt = now + 900
        )

        coEvery { scheduledBookingRepo.getAllBookings() } returns listOf(booking)
        coEvery { scheduledBookingRepo.getBooking(13L) } returns booking

        scheduler.checkBookings()

        coVerify(exactly = 0) { dao.getAllTrainingsList() }
        assertFalse(apiClient.bookTrainingCalled)
    }

    @Test
    fun `advancing to a new weekly occurrence resets retry state`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now - 86400
        val booking = ScheduledBooking(
            id = 10L,
            trainingId = "t1",
            className = "Laps Swimming",
            startTime = startTime,
            retryCount = 7,
            lastFailureReason = RetryFailureReason.CLASS_FULL
        )
        val occurrence = scheduler.nextOccurrence(startTime, now)
        val training = createTraining("t1", "Laps Swimming", occurrence)

        var getBookingCalls = 0
        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns false
        coEvery { scheduledBookingRepo.getBooking(10L) } answers {
            if (getBookingCalls++ == 0) {
                booking
            } else {
                booking.copy(startTime = occurrence, retryCount = 0, lastFailureReason = null)
            }
        }
        coEvery { dao.getAllTrainingsList() } returns listOf(training)
        coEvery { dao.getTrainingById("t1") } returns null
        apiClient.htmlToReturn = trainingDetailsDocument("Laps Swimming")
        apiClient.bookResult = Result.failure(Exception("boom"))

        scheduler.processSingleBooking(10L)

        coVerify { scheduledBookingRepo.advanceToOccurrence(10L, occurrence) }
        coVerify { scheduledBookingRepo.recordRetryFailure(10L, 1, RetryFailureReason.UNKNOWN) }
    }

    @Test
    fun `a booking stopped mid-attempt is not written back or retried`() = testScope.runTest {
        val now = System.currentTimeMillis() / 1000
        val startTime = now + 3 * 86400
        val active = ScheduledBooking(id = 11L, trainingId = "t1", className = "Laps Swimming", startTime = startTime)
        val training = createTraining("t1", "Laps Swimming", startTime)

        var getBookingCalls = 0
        coEvery { sessionRepository.getCalendarConflictCheckEnabled() } returns false
        coEvery { scheduledBookingRepo.getBooking(11L) } answers {
            if (getBookingCalls++ == 0) active else active.copy(status = ScheduledBookingStatus.STOPPED)
        }
        coEvery { dao.getAllTrainingsList() } returns listOf(training)
        coEvery { dao.getTrainingById("t1") } returns null
        apiClient.htmlToReturn = trainingDetailsDocument("Laps Swimming")
        apiClient.bookResult = Result.failure(Exception("boom"))

        val result = scheduler.processSingleBooking(11L)

        assertFalse(result)
        coVerify(exactly = 0) { scheduledBookingRepo.recordRetryFailure(any(), any(), any()) }
        coVerify(exactly = 0) { alarmScheduler.scheduleBooking(any(), any()) }
        verify(exactly = 0) { notificationManager.showBookingRetry(any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }
}
