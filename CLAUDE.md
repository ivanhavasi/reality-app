# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

This is a real estate aggregator application built with Kotlin and Quarkus that collects, processes, and serves property listings from multiple Czech real estate portals (Sreality, Bezrealitky, iDNES Reality). The application scrapes listings, deduplicates them, stores them in MongoDB, and notifies users about new listings via email, Discord, or custom webhooks.

## Build Commands

```bash
# Build the entire project
./gradlew build

# Run the application (Quarkus dev mode)
./gradlew quarkusDev

# Run unit tests (fakes only, no DB or network)
./gradlew :service:test :rest:test :sreality:test :bezrealitky:test :idnes:test

# Integration tests (*IT, application module) wipe the `apartments` collection of the `reality` database.
# If MONGODB_CONNECTION_STRING is set, Dev Services are skipped and they run against that database: unset it first.
./gradlew :application:test

# Clean build
./gradlew clean build
```

## Architecture

The application follows **hexagonal architecture** with clear separation between modules:

### Module Structure

- **`model/`** - Shared domain models and commands
  - Contains core entities: `Apartment`, `User`, `Notification`, `SentNotification`
  - Command pattern for operations (e.g., `GetRealEstatesCommand`, `SendNotificationsCommand`)
  - Enums for types: `ProviderType`, `NotificationType`, `BuildingType`, `TransactionType`

- **`service/`** - Core business logic
  - `RealEstateService`: Main orchestrator for fetching and saving apartments
  - `UserNotificationService`: Handles notification logic
  - Provider pattern: `RealEstatesProvider` interface for extensibility
  - Repository interfaces for data access (implementations in `mongo/`)

- **`rest/`** - REST API layer
  - Controllers: `RealEstateController`, `UserController`
  - External API clients: `DiscordApi`, `MailjetApi` (using Quarkus REST Client)
  - Security: Google OIDC authentication with role-based access control

- **`mongo/`** - MongoDB persistence
  - Entities with custom codecs for type conversions
  - Repository implementations using MongoDB reactive driver with Kotlin coroutines
  - Mongock migrations in `migration/` directory (note: `004` creates a redundant ascending/descending `updatedAt` index pair)

- **`sreality/`, `bezrealitky/`, `idnes/`** - Provider-specific implementations
  - Each implements `RealEstatesProvider` interface
  - Sreality uses REST API, Bezrealitky/iDNES use HTML scraping (Jsoup)
  - `locality.district` is the city part ("Karlín") on every portal; Sreality apartments stored before October 2026 have the numbered district ("Praha 8") instead
  - Coordinates: Sreality sends GPS; Bezrealitky cards have none, so they are read from the page's embedded `__NEXT_DATA__` (apolloCache `Advert:<id>`, `BezrealitkyGps.kt`); iDNES list pages have none
  - Anything still without coordinates (mostly iDNES) is located from its street by `AddressLocator`: OpenStreetMap Nominatim structured street search (`RestNominatimClient`, config key `nominatim-api`), at most one request per second, every answer including "unknown street" cached per street+city in the `geocodingCache` collection; a long street's piece in the listing's city part is used, otherwise the street's middle. Runs on every scrape before dedup and as phase 2 of the coordinates backfill. Street-level only: never the exact building
  - Convert provider-specific models to common `Apartment` model

- **`application/`** - Main entry point
  - Aggregates all modules
  - Contains `application.yaml` configuration
  - Minimal code - just a marker class for Quarkus to bootstrap

### Key Architectural Patterns

**Provider Pattern**: Adding a new real estate portal requires:
1. Create a new module (e.g., `newportal/`)
2. Implement `RealEstatesProvider` interface
3. Mark implementation as `@ApplicationScoped` (auto-discovered by CDI)
4. Add module to `application/build.gradle.kts`

**Duplicate Detection** (`RealEstateService.filterApartments()`, fingerprint in `service/util/FingerprintUtil.kt`):
- Candidates come from `findByIdOrFingerprint`: same `externalId`, same fingerprint, or a stored `duplicates.id`
- **Apartments**: fingerprint `"{type}-{city}-{street}-{subCategory}-{TX}"`; a listing is a duplicate if it has the same id, or the same fingerprint with a size within 5%
- **Land** (`BuildingType.LAND`, `subCategory` = `LandSubCategory.name`): fingerprint `"land-{city}-{TX}-{area}"` (street and subtype dropped: often missing, and portals classify plots differently). A listing is a duplicate if it has the same id, is a known duplicate (`duplicates.id`), or is the same area **on another portal** with a price within 15% and no conflicting city part (`locality.district`, compared via `toComparableCityPart`). Within one portal a different id is never a duplicate
- **Houses** (`BuildingType.HOUSE`, `subCategory` = `HouseSubCategory.name` or null, `sizeInM2` = usable area, `landSizeInM2` = plot area or null): fingerprint `"house-{city}-{TX}-{usable area}"` (plot left out: missing or a "1 m²" placeholder on some portals). Same rules as land, plus no conflicting street (`toComparableStreet`) and equal plot areas when both are known: houses in one development share area and price
- A duplicate is stored in the original's `duplicates` array (with its `id`) when it comes from a new portal or is cheaper; otherwise it is dropped. Its `foundAt` is when it was stored; migration 011 dated the last duplicate of older listings from `updatedAt`, earlier ones have none
- A stored listing without coordinates takes them from any match seen later, kept as a duplicate or not (`bulkUpdateLocations`: only fills missing coordinates, leaves `updatedAt` alone, never notifies)
- A listing an admin corrected (`correctedAt` set) is recognised by its own id and its copies' ids alone, whatever address, size or type the portal sends; copies stored without an id can't be. `portalPrice` (on the listing and on each duplicate) is the price the admin replaced: the portal repeating it is not a new lower price
- New persisted fields must be nullable: the bson-kotlin codec ignores Kotlin defaults on decode

**Scheduled Scraping**: `RealityScheduler` has three jobs sharing a mutex, all with `SKIP` concurrency:
- Apartments (`reality.scheduler.cron`, every 30 minutes 6-23h): SALE, then RENT; providers in parallel; up to 5 pages (22 items) per provider, stopping at the first page with nothing new
- Land (`reality.scheduler.land-cron`, env `LAND_SCHEDULER_CRON`, default `"off"`): Prague building plots for sale; providers one after another (so a plot on two portals in one run is merged); every page is scanned (up to 12) because portals reorder by "bump"
- Houses (`reality.scheduler.house-cron`, env `HOUSE_SCHEDULER_CRON`, default `"off"`): Prague houses for sale, same as land but up to 50 pages (~70 requests per run; iDNES pages take 6-16 s)
- Random delays between requests (700-2500ms) to avoid detection
- Cron values must be quoted; only `"off"`/`"disabled"` disable a job (a bare YAML `off` or `"-"` fails startup)

**Notification System**: Event-driven architecture:
- When new apartments are saved, `UserNotificationService` finds matching user filters
- `NotificationFilter.area` (optional circle: center, `radiusInMeters` 100-20 000, validated in `UserController`) is checked in Kotlin after the Mongo query, by straight-line distance. A listing without coordinates matches unless `includeWithoutLocation` is false (null = true); iDNES positions are only street-level. A listing first stored without coordinates is checked again with the copy's coordinates when a copy from a new portal or a cheaper one is kept
- Handlers: `EmailNotificationEventHandler`, `DiscordWebhookNotificationEventHandler`, `WebhookNotificationEventHandler`
- Sent notifications are recorded via `SentNotificationRepository` (for history only; it is not consulted before sending)

## Configuration

Environment variables required (defined in `application.yaml`):
- `MONGODB_CONNECTION_STRING` - MongoDB connection string
- `MONGODB_DATABASE` - Database name
- `GOOGLE_CLIENT_ID` - Google OIDC client ID for authentication
- `MAILJET_USERNAME`, `MAILJET_PASSWORD` - Email service credentials
- `GOOGLE_CLIENT_SECRET` - Google OAuth client secret for the sign-in code exchange and token refresh (startup works without it; sign-in then fails)

REST clients configured for external services:
- Sreality API: `https://www.sreality.cz`
- Bezrealitky: `https://www.bezrealitky.cz`
- iDNES Reality: `https://reality.idnes.cz`
- Discord webhooks: `https://discord.com`
- Mailjet email: `https://api.mailjet.com`

Observability: OpenTelemetry configured to export to Grafana Alloy (endpoint: `http://grafana-alloy:4317`)

## Tech Stack

- **Language**: Kotlin 2.0.21 with JVM 21, explicit API mode enabled
- **Framework**: Quarkus 3.17.5
- **Build**: Gradle with Kotlin DSL
- **Database**: MongoDB with reactive driver + Mongock migrations
- **Async**: Kotlin coroutines throughout (suspend functions)
- **REST**: JAX-RS with Quarkus REST Client (formerly RESTEasy Reactive)
- **HTML Parsing**: Jsoup (for Bezrealitky, iDNES)
- **Auth**: Quarkus OIDC with Google provider
- **Testing**: JUnit 5, Testcontainers, kotlinx-coroutines-test

## Important Notes

- All subprojects enforce **explicit API mode** - public APIs must be marked with `public`/`internal`
- Coroutines are used extensively - most service methods are `suspend fun`
- MongoDB operations use reactive driver adapted with Kotlin coroutines (not blocking)
- Security: `/api/real-estates/process` (POST, `?building=&transaction=&landSubCategory=`) requires ADMIN role, GET endpoints require USER role except `/api/real-estates/{id}` and `/api/statistics/market` (public)
- Admin jobs (`/api/admin/jobs`, ADMIN only): `POST /scrape` and `POST /backfill-coordinates` (`?building=&transaction=`) return 202 and run in the background (`AdminJobService`, one at a time, kept in memory only); `GET` lists the last 20 with progress. They share `PortalLock` with `RealityScheduler`, so a job waits while a scheduled scrape runs. The backfill re-reads up to 100 pages of providers with `providesCoordinates` and only fills missing coordinates
- Correcting a listing (`PUT /api/real-estates/{id}`, ADMIN, `ListingCorrectionService`): the body (`CorrectListingCommand`) replaces every editable field, copies' prices included (by index, the array is only ever appended to). Without coordinates the listing is located from its street, 400 when that fails (the admin then places a pin). Recalculates the fingerprint, prices per m² and `nearbyDistances`; the rest is calculated on read. Leaves `updatedAt` alone, notifies nobody, and doesn't merge the listing with another one it now matches
- Listings map (`GET /api/real-estates/map`, USER): the list's filters, only listings with coordinates, slim `RealEstateMapPoint`s, newest 500 at most. `updatedWithin=DAY|WEEK|MONTH|HALF_YEAR|YEAR` (400 for anything else, absent = any age) keeps listings whose `updatedAt` falls in the period: set on insert and bumped when a duplicate is stored (new portal or lower price), not when coordinates are filled in
- Market statistics (`GET /api/statistics/market`): `subCategory` may repeat (`?subCategory=2+kk&subCategory=2+1`) and the listings of all given layouts are pooled into one row per period
- Area price (`GET /api/real-estates/{id}/area-price`, public like the detail, `AreaPriceService`): the listing's lowest price per m² across portals against the median of listings with the same type and transaction, a size within 1.5×, created in the last 12 months, within 500 m, else 1 km, else 2 km (the first radius with at least 10). 204 without coordinates, without enough neighbours, or when the listing is 3× off the median (placeholder price). Bounding-box query on index `mainCategory_transactionType_latitude_longitude` (migration 008), exact distance filtered in Kotlin
- Nearby places (`GET /api/real-estates/{id}/nearby`, public, `NearbyPlacesService`): the nearest place of each `PlaceCategory` within 10 km, straight-line, via `$geoNear` on the `places` collection (index `category_location_2dsphere`, migration 010). Places come from OpenStreetMap through the Overpass API (`RestOverpassClient`, config key `overpass-api`) for Prague's box plus ~3 km, imported by `PlaceImportService`: admin job `POST /api/admin/jobs/import-places` (no portal lock) and `reality.scheduler.places-cron` (env `PLACES_SCHEDULER_CRON`, default monthly). The public server often answers 504 when busy: each category is retried over ~7.5 min, and one that still fails or comes back empty keeps its old places while the rest are updated (job ends FAILED naming them). Parks keep only those of at least 0.5 ha; their outline (multipolygon ways joined into rings, densified to a point per 25 m) is stored as a MultiPoint, so distance is to the edge; other places are one point (a building's center)
- Distance filter (`near=TRAIN:500`, repeatable, on the list and the map; 400 when malformed): the listing's nearest place of every given category must be within that many meters. Read from `nearbyDistances` (category → meters) stored on the apartment document, not part of `ApartmentEntity`. `ListingDistanceService` measures listings that have coordinates but no distances after every scrape and coordinates backfill, and all of them again after a places import: one run at a time, newest first, always after the portal lock is released. Up to 100 listings are looked up with `$geoNear`, more are calculated in memory (`NearestPointIndex`): the production database is remote, so a lookup per listing and category is far too slow for the whole catalogue. Listings without coordinates never match
- Sign-in (`/api/auth`, public): the browser sends a Google auth code to `POST /login` (`AuthService`, `RestGoogleAuthClient`, config key `google-oauth-api`, env `GOOGLE_CLIENT_SECRET`); the refresh token goes into the HttpOnly cookie `reality_refresh` (path `/api/auth`) and the response is `{accessToken, expiresIn}`. Google sends a refresh token only on a user's first consent, so it is also kept per email in `googleRefreshTokens` and reused on later sign-ins. `POST /refresh` trades the cookie for a new access token (401 and cookie cleared when missing or rejected), `POST /logout` clears the cookie. Bearer access tokens are still verified by Quarkus OIDC through Google's userinfo
- Users: roles are `USER` (every new user) and `ADMIN` (set by hand in the DB). Users are created on first login by `MongoIdentityAugmentor`; `users.email` has a unique index (migration 007, which first merged existing duplicates into `usersMergedDuplicates`), and `save` returns the existing user when parallel first requests race
- Favorites (`/api/users/{userId}/favorites`, `@RequireUserMatch`): `GET` the starred listings newest first (listings no longer stored are left out), idempotent `PUT`/`DELETE /{listingId}` (404 for an unknown listing). Collection `favoriteListings`, unique `userId`+`listingId` index (migration 009)
- `@RequireUserMatch` endpoints allow only the user whose id is in the path (ADMIN bypasses); notification repository operations are scoped by user id
- Kotlin default values on JAX-RS resource params are ignored: every non-null query param needs `@DefaultValue`
- Schedulers are configured via `reality.scheduler.cron`, `reality.scheduler.land-cron` and `reality.scheduler.house-cron`
- CORS configured for `https://reality.havasi.me` origin