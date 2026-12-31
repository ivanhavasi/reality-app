package cz.havasi.reality.app.mongo.entity

import cz.havasi.reality.app.mongo.entity.type.ProviderTypeEntity
import io.quarkus.runtime.annotations.RegisterForReflection
import org.bson.types.ObjectId
import java.time.OffsetDateTime

@RegisterForReflection
public data class ApartmentEntity(
    val _id: ObjectId, // custom id for MongoDB
    val externalId: String, // is the same as Apartment.id
    val fingerprint: String,
    val name: String,
    val url: String,
    val price: Double,
    val pricePerM2: Double?,
    val sizeInM2: Double,
    val landSizeInM2: Double?, // nullable: the codec ignores defaults, so documents stored before this field decode as null
    val currency: String,
    val locality: LocalityEntity,
    val mainCategory: String,
    val subCategory: String?,
    val transactionType: String,
    val images: List<String> = emptyList(),
    val description: String? = null,
    val provider: ProviderTypeEntity = ProviderTypeEntity.UNKNOWN,
    val duplicates: List<ApartmentDuplicateEntity> = listOf(),
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val portalPrice: Double? = null,
    val correctedAt: OffsetDateTime? = null,
)

@RegisterForReflection
public data class ApartmentDuplicateEntity(
    val url: String,
    val price: Double,
    val pricePerM2: Double?,
    val images: List<String> = emptyList(),
    val provider: ProviderTypeEntity = ProviderTypeEntity.UNKNOWN,
    val id: String? = null, // nullable: the codec ignores defaults, so documents stored before this field decode as null
    val foundAt: OffsetDateTime? = null,
    val portalPrice: Double? = null,
)

@RegisterForReflection
public data class LocalityEntity(
    val city: String,
    val district: String?,
    val street: String?,
    val streetNumber: String?,
    val latitude: Double?,
    val longitude: Double?,
)
