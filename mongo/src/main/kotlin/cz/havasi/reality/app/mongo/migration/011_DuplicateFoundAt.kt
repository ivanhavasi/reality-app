package cz.havasi.reality.app.mongo.migration

import com.mongodb.client.MongoDatabase
import cz.havasi.reality.app.mongo.DatabaseNames.APARTMENT_COLLECTION_NAME
import io.mongock.api.annotations.ChangeUnit
import io.mongock.api.annotations.Execution
import io.mongock.api.annotations.RollbackExecution
import org.bson.Document

// updatedAt is bumped only when a duplicate is stored, so it is the date of the last one; earlier ones stay unknown
@ChangeUnit(
    id = "011_DuplicateFoundAt",
    order = "011",
    author = "ivan_havasi",
)
public class DuplicateFoundAt {
    @Execution
    public fun migration(mongoDatabase: MongoDatabase) {
        val lastIndex = Document("\$subtract", listOf(Document("\$size", "\$duplicates"), 1))
        val duplicate = Document("\$arrayElemAt", listOf("\$duplicates", "\$\$index"))
        val dated = Document("\$mergeObjects", listOf(duplicate, Document("foundAt", "\$updatedAt")))
        val duplicates = Document(
            "\$map",
            Document("input", Document("\$range", listOf(0, Document("\$size", "\$duplicates"))))
                .append("as", "index")
                .append("in", Document("\$cond", listOf(Document("\$eq", listOf("\$\$index", lastIndex)), dated, duplicate))),
        )

        mongoDatabase.getCollection(APARTMENT_COLLECTION_NAME).updateMany(
            Document("duplicates.0", Document("\$exists", true))
                .append("duplicates.foundAt", Document("\$exists", false)),
            listOf(Document("\$set", Document("duplicates", duplicates))),
        )
    }

    @RollbackExecution
    public fun rollback(mongoDatabase: MongoDatabase) {
        // no rollback
    }
}
