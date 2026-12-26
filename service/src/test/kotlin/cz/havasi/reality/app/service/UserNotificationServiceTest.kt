package cz.havasi.reality.app.service

import cz.havasi.reality.app.model.Apartment
import cz.havasi.reality.app.model.BuildingType
import cz.havasi.reality.app.model.DiscordWebhookNotification
import cz.havasi.reality.app.model.EmailNotification
import cz.havasi.reality.app.model.Notification
import cz.havasi.reality.app.model.NotificationArea
import cz.havasi.reality.app.model.NotificationFilter
import cz.havasi.reality.app.model.TransactionType
import cz.havasi.reality.app.model.WebhookNotification
import cz.havasi.reality.app.model.command.AddUserNotificationCommand
import cz.havasi.reality.app.model.command.FindUserNotificationsForFilterCommand
import cz.havasi.reality.app.model.command.UpdateUserNotificationCommand
import cz.havasi.reality.app.model.event.HandleNotificationsEvent
import cz.havasi.reality.app.model.type.ProviderType
import cz.havasi.reality.app.service.repository.UserNotificationRepository
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

internal class UserNotificationServiceTest {
    // Karlín, Křižíkova; Vinohrady is ~2.4 km south-east
    private val karlin = 50.0928 to 14.4510
    private val vinohrady = 50.0755 to 14.4700

    @Test
    fun `alert without an area is sent wherever the listing is`() = runTest {
        assertEquals(listOf("everywhere"), notifiedFor(listingAt(vinohrady), alert("everywhere", area = null)))
    }

    @Test
    fun `alert is sent for a listing inside its area`() = runTest {
        assertEquals(listOf("karlin"), notifiedFor(listingAt(karlin), alert("karlin", areaAround(karlin, 500))))
    }

    @Test
    fun `alert is not sent for a listing outside its area`() = runTest {
        assertEquals(emptyList<String>(), notifiedFor(listingAt(vinohrady), alert("karlin", areaAround(karlin, 2_000))))
    }

    @Test
    fun `a listing without coordinates is sent unless the alert asks for an exact location`() = runTest {
        val notified = notifiedFor(
            listingAt(null),
            alert("default", areaAround(karlin, 1_000)),
            alert("included", areaAround(karlin, 1_000, includeWithoutLocation = true)),
            alert("excluded", areaAround(karlin, 1_000, includeWithoutLocation = false)),
        )

        assertEquals(listOf("default", "included"), notified)
    }

    private suspend fun notifiedFor(apartment: Apartment, vararg alerts: Notification): List<String> {
        val emailEvents = RecordingEvent<HandleNotificationsEvent<EmailNotification>>()
        UserNotificationService(
            FixedNotificationRepository(alerts.toList()),
            emailEvents,
            RecordingEvent<HandleNotificationsEvent<WebhookNotification>>(),
            RecordingEvent<HandleNotificationsEvent<DiscordWebhookNotification>>(),
        ).sendUserNotificationsForApartments(listOf(apartment))
        return emailEvents.fired.flatMap { event -> event.notifications.map { it.name } }
    }

    private fun listingAt(point: Pair<Double, Double>?): Apartment =
        apartment("a1", ProviderType.SREALITY, 60.0, 9_000_000.0).let {
            it.copy(locality = it.locality.copy(latitude = point?.first, longitude = point?.second))
        }

    private fun areaAround(point: Pair<Double, Double>, radiusInMeters: Int, includeWithoutLocation: Boolean? = null) =
        NotificationArea(point.first, point.second, radiusInMeters, includeWithoutLocation)

    private fun alert(name: String, area: NotificationArea?) =
        EmailNotification(
            id = name,
            name = name,
            filter = NotificationFilter(BuildingType.APARTMENT, TransactionType.SALE, null, null, null, area),
            userId = "u1",
            updatedAt = OffsetDateTime.MIN,
            createdAt = OffsetDateTime.MIN,
            email = "test@example.com",
            enabled = true,
        )
}

// stands in for the Mongo query, which already matched type, transaction, size, price and layout
private class FixedNotificationRepository(private val notifications: List<Notification>) : UserNotificationRepository {
    override suspend fun addUserNotification(command: AddUserNotificationCommand): String = error("unused")
    override suspend fun removeUserNotification(userId: String, notificationId: String): Boolean = error("unused")
    override suspend fun updateUserNotification(command: UpdateUserNotificationCommand): Boolean = error("unused")
    override suspend fun getUserNotifications(userId: String): List<Notification> = error("unused")
    override suspend fun getUserNotificationById(notificationId: String): Notification = error("unused")
    override suspend fun findUserNotificationsForFilter(command: FindUserNotificationsForFilterCommand): List<Notification> =
        notifications
}
