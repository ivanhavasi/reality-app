package cz.havasi.reality.app.repository.mongo

import com.mongodb.client.MongoClient
import cz.havasi.reality.app.AbstractIT
import cz.havasi.reality.app.helper.ApartmentHelper.APARTMENT_ENTITY
import cz.havasi.reality.app.mongo.entity.ApartmentDuplicateEntity
import cz.havasi.reality.app.mongo.migration.DuplicateFoundAt
import cz.havasi.reality.app.repository.mongo.TestDatabaseNames.TEST_DB_NAME
import io.quarkus.test.junit.QuarkusTest
import io.smallrye.mutiny.coroutines.awaitSuspending
import jakarta.inject.Inject
import kotlinx.coroutines.test.runTest
import org.bson.types.ObjectId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.time.ZoneOffset.UTC

@QuarkusTest
internal class DuplicateFoundAtMigrationIT : AbstractIT() {
    @Inject
    lateinit var mongoClient: MongoClient

    private val updatedAt = OffsetDateTime.of(2026, 5, 4, 10, 20, 30, 0, UTC)
    private val known = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, UTC)

    @Test
    fun `only the last duplicate is dated and nothing else changes`() = runTest {
        val first = ApartmentDuplicateEntity(url = "first", price = 2.0, pricePerM2 = null, images = listOf("a", "b"), id = "d1")
        val last = ApartmentDuplicateEntity(url = "last", price = 1.0, pricePerM2 = 0.5)
        val entity = { id: String, duplicates: List<ApartmentDuplicateEntity> ->
            APARTMENT_ENTITY.copy(_id = ObjectId.get(), externalId = id, fingerprint = id, duplicates = duplicates, updatedAt = updatedAt)
        }
        val entities = listOf(
            entity("none", emptyList()),
            entity("one", listOf(last)),
            entity("two", listOf(first, last)),
            entity("dated", listOf(first, last.copy(foundAt = known))),
        )
        apartmentCollection.insertMany(entities).awaitSuspending()

        repeat(2) { DuplicateFoundAt().migration(mongoClient.getDatabase(TEST_DB_NAME)) }

        val migrated = apartmentCollection.find().collect().asList().awaitSuspending().associateBy { it.externalId }
        assertEquals(entities[0], migrated["none"])
        assertEquals(entities[1].copy(duplicates = listOf(last.copy(foundAt = updatedAt))), migrated["one"])
        assertEquals(entities[2].copy(duplicates = listOf(first, last.copy(foundAt = updatedAt))), migrated["two"])
        assertEquals(entities[3], migrated["dated"])
    }
}
