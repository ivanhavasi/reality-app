package cz.havasi.reality.app.rest.controller

import cz.havasi.reality.app.rest.controller.model.ResponseId
import cz.havasi.reality.app.rest.controller.util.wrapToNoContent
import cz.havasi.reality.app.rest.controller.util.wrapToOk
import cz.havasi.reality.app.rest.security.RequireUserMatch
import cz.havasi.reality.app.model.Notification
import cz.havasi.reality.app.model.NotificationArea
import cz.havasi.reality.app.model.SentNotification
import cz.havasi.reality.app.model.User
import cz.havasi.reality.app.model.command.AddNotificationCommand
import cz.havasi.reality.app.model.command.AddUserNotificationCommand
import cz.havasi.reality.app.model.command.CreateUserCommand
import cz.havasi.reality.app.model.command.GetSentNotifications
import cz.havasi.reality.app.model.type.NotificationType
import cz.havasi.reality.app.model.type.UserRole.Companion.USER_ROLE
import cz.havasi.reality.app.model.util.Paging
import cz.havasi.reality.app.service.SentNotificationService
import cz.havasi.reality.app.service.UserNotificationService
import cz.havasi.reality.app.service.UserService
import io.quarkus.security.identity.SecurityIdentity
import jakarta.annotation.security.RolesAllowed
import jakarta.ws.rs.*
import jakarta.ws.rs.core.MediaType
import org.jboss.resteasy.reactive.RestResponse

@Path("/api/users")
@Produces(MediaType.APPLICATION_JSON)
internal open class UserController(
    private val userService: UserService,
    private val userNotificationService: UserNotificationService,
    private val sentNotificationService: SentNotificationService,
    private val identity: SecurityIdentity,
) {
    @Deprecated("Shouldn't be directly called by the client or another function as user is created while logging if for the first time.")
    open suspend fun createUser(createUserCommand: CreateUserCommand): RestResponse<ResponseId> =
        userService
            .createUser(createUserCommand)
            .let { ResponseId(it).wrapToOk() }

    @GET
    @Path("/me")
    @RolesAllowed(USER_ROLE)
    open suspend fun getMe(): RestResponse<User> =
        userService
            .getUserById(identity.getAttribute("id"))
            .wrapToOk()

    @GET
    @Path("/{userId}")
    @RequireUserMatch
    open suspend fun getUserById(@PathParam("userId") userId: String): RestResponse<User> =
        userService
            .getUserById(userId)
            .wrapToOk()

    @POST
    @RequireUserMatch
    @Path("/{userId}/notifications")
    open suspend fun addUserNotification(
        @PathParam("userId") userId: String,
        addNotificationCommand: AddNotificationCommand,
    ): RestResponse<ResponseId> {
        addNotificationCommand.filter.area?.validate()
        return userNotificationService
            .addUserNotification(AddUserNotificationCommand(userId, addNotificationCommand))
            .let { ResponseId(it).wrapToOk() }
    }

    private fun NotificationArea.validate() {
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) {
            throw BadRequestException("Area center $latitude, $longitude is not a valid coordinate")
        }
        if (radiusInMeters !in MIN_AREA_RADIUS_IN_METERS..MAX_AREA_RADIUS_IN_METERS) {
            throw BadRequestException(
                "Area radius must be between $MIN_AREA_RADIUS_IN_METERS and $MAX_AREA_RADIUS_IN_METERS meters",
            )
        }
    }

    @GET
    @RequireUserMatch
    @Path("/{userId}/notifications")
    open suspend fun getUserNotifications(
        @PathParam("userId") userId: String,
    ): RestResponse<List<Notification>> =
        userNotificationService
            .getUserNotifications(userId)
            .wrapToOk()

    @GET
    @RequireUserMatch
    @Path("/{userId}/notifications/sent")
    open suspend fun getUserSentNotifications(
        @PathParam("userId") userId: String,
        @DefaultValue("0") @QueryParam("offset") offset: Int,
        @DefaultValue("20") @QueryParam("limit") limit: Int,
        @QueryParam("apartmentId") apartmentId: String?,
        @QueryParam("notificationType") notificationType: String?,
    ): RestResponse<List<SentNotification>> =
        sentNotificationService
            .getSentNotifications(
                createGetSentNotificationsCommand(userId, apartmentId, notificationType, offset, limit),
            )
            .wrapToOk()

    @DELETE
    @RequireUserMatch
    @Path("/{userId}/notifications/{notificationId}")
    open suspend fun removeUserNotification(
        @PathParam("userId") userId: String,
        @PathParam("notificationId") notificationId: String,
    ): RestResponse<Nothing> =
        userNotificationService
            .removeUserNotification(userId, notificationId)
            .takeIf { it }
            ?.wrapToNoContent()
            ?: throw ServerErrorException("Notification was not removed.", 500)

    @POST
    @RequireUserMatch
    @Path("/{userId}/notifications/{notificationId}/enable")
    open suspend fun enableUserNotification(
        @PathParam("userId") userId: String,
        @PathParam("notificationId") notificationId: String,
    ): RestResponse<Nothing> =
        userNotificationService
            .enableUserNotification(userId, notificationId)
            .takeIf { it }
            ?.wrapToNoContent()
            ?: throw ServerErrorException("Notification was not enabled.", 500)

    @POST
    @RequireUserMatch
    @Path("/{userId}/notifications/{notificationId}/disable")
    open suspend fun disableUserNotification(
        @PathParam("userId") userId: String,
        @PathParam("notificationId") notificationId: String,
    ): RestResponse<Nothing> =
        userNotificationService
            .disableUserNotification(userId, notificationId)
            .takeIf { it }
            ?.wrapToNoContent()
            ?: throw ServerErrorException("Notification was not disabled.", 500)

    private fun createGetSentNotificationsCommand(
        userId: String,
        apartmentId: String?,
        notificationType: String?,
        offset: Int,
        limit: Int,
    ) = GetSentNotifications(
        userId = userId,
        paging = Paging(
            offset = offset.coerceAtLeast(0),
            limit = limit.coerceIn(10, 20),
            sortBy = "sentAt",
        ),
        apartmentId = apartmentId,
        notificationType = notificationType?.let {
            when (it) {
                "discord" -> NotificationType.DISCORD
                "email" -> NotificationType.EMAIL
                "webhook" -> NotificationType.WEBHOOK
                else -> null
            }
        },
    )
}

private const val MIN_AREA_RADIUS_IN_METERS = 100
private const val MAX_AREA_RADIUS_IN_METERS = 20_000
