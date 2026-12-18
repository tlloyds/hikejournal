package com.hikejournal.app.data

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.hikejournal.app.BuildConfig
import com.hikejournal.app.data.local.OfflineDatabase
import com.hikejournal.app.tracking.TrackingRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class HikeDeletionResult(
    val notice: String? = null,
    val warning: String? = null,
)

data class CachedMapData(
    val sightings: List<Sighting>,
    val routeSegments: List<List<RoutePoint>>,
    val available: Boolean,
)

private const val HIKE_PHOTO_PAGE_SIZE = 100

private fun cacheMetricName(file: File): String = when {
    file.name == "hikes.json" -> "hikes"
    file.name == "sightings.json" -> "sightings"
    file.name == "map-routes.json" -> "map_routes"
    file.name.startsWith("hike-") -> "hike_detail"
    file.name.startsWith("species-index-") -> "species_index"
    file.name.startsWith("species-") -> "species_data"
    else -> file.nameWithoutExtension.takeIf { it.matches(Regex("[A-Za-z_-]+")) } ?: "cache"
}

internal fun expectedPhotoPageOffsets(expectedPhotoCount: Int?): List<Int> =
    expectedPhotoCount
        ?.takeIf { it > 0 }
        ?.let { count -> (0 until count step HIKE_PHOTO_PAGE_SIZE).toList() }
        .orEmpty()

class HikeJournalRepository(context: Context) {
    private val appContext = context.applicationContext
    private val api = HikeJournalApi(appContext)
    private val accountStoragePreferences = appContext.getSharedPreferences(
        "hikejournal_account_storage",
        Context.MODE_PRIVATE,
    )
    private val riverGaugePreferences = RiverGaugePreferences(appContext)
    private val locationLibraryPreferences = LocationLibraryPreferences(appContext)
    private val fieldChecklistPreferences = FieldChecklistPreferences(appContext)
    private val inatUpdatePreferences = appContext.getSharedPreferences(
        "hikejournal_inat_updates",
        Context.MODE_PRIVATE,
    )
    private val fieldChecklistSpeciesSearch = FieldChecklistSpeciesSearchClient()
    private val outdoorConditions = OutdoorConditionsClient()
    private val fieldQueue = FieldOperationQueue(appContext)
    private val trackingRepository = TrackingRepository.get(appContext)
    private val cacheDirectory = File(context.filesDir, "journal-cache").apply { mkdirs() }
    private val foodUsePreferences = FoodUsePreferences(context)
    private val cacheLoadLocks = ConcurrentHashMap<String, Mutex>()
    private val recentlyLoadedHikes = ConcurrentHashMap<String, Long>()
    private val recentlyLoadedSpeciesIndexes = ConcurrentHashMap<String, Long>()
    private val recentlyLoadedSpeciesDetails = ConcurrentHashMap<String, Long>()

    init {
        // Upgrade builds already have an authenticated canonical subject. Recording that
        // identity lets a later account switch quarantine any work from this installation.
        api.authAccount?.let { account ->
            if (accountStoragePreferences.getString("owner_scope", null) == null) {
                runCatching { rememberStorageScope(account) }
            }
        }
    }

    val syncStatus = fieldQueue.status

    val serverUrl: String get() = api.serverUrl
    val pairingKey: String get() = api.pairingKey
    val authAccount: AuthAccount? get() = api.authAccount
    val hasStoredSession: Boolean get() = api.hasStoredSession

    fun wasHikeLoadedRecently(hikeId: String, maxAgeMs: Long = 30_000L): Boolean {
        val loadedAt = recentlyLoadedHikes[hikeId] ?: return false
        val age = SystemClock.elapsedRealtime() - loadedAt
        if (age < 0L || age > maxAgeMs) {
            recentlyLoadedHikes.remove(hikeId, loadedAt)
            return false
        }
        return true
    }

    fun invalidateHikeLoad(hikeId: String) {
        recentlyLoadedHikes.remove(hikeId)
    }

    suspend fun authenticateGoogle(credential: String, nonce: String): AuthAccount {
        val account = api.authenticateGoogle(credential, nonce)
        ensureAccountStorageScope(account)
        return account
    }

    suspend fun refreshAuthSession(): AuthAccount = api.refreshAuthSession()

    suspend fun signOut(keepLocalWork: Boolean = false): SignOutReview? = AccountSignOutTransition.run {
        val review = runCatching { inspectSignOutReview(appContext) }
            .getOrElse { failure ->
                SignOutReview(
                    canVerify = false,
                    readError = failure.message ?: failure.javaClass.simpleName,
                )
            }
        if (!keepLocalWork && !review.maySignOut) return@run review
        api.authAccount?.let { account -> rememberStorageScope(account) }
        SyncScheduler.cancel(appContext)
        api.signOut()
        if (!keepLocalWork) clearLocalAccountData()
        null
    }

    suspend fun deleteAccount() = AccountSignOutTransition.run {
        val checklistOwner = fieldChecklistOwnerScope()
        val inatScope = inatUpdateStorageScope()
        SyncScheduler.cancel(appContext)
        api.deleteAccount()
        fieldChecklistPreferences.clear(checklistOwner)
        inatUpdatePreferences.edit()
            .remove("job:$inatScope")
            .remove("decisions:$inatScope")
            .apply()
        clearLocalAccountData()
        accountStoragePreferences.edit().remove("owner_scope").apply()
    }

    private suspend fun ensureAccountStorageScope(account: AuthAccount) {
        val currentScope = storageScope(account, api.serverUrl)
        val previousScope = accountStoragePreferences.getString("owner_scope", null)
        if (previousScope == currentScope) return
        AccountSignOutTransition.run {
            val report = runCatching { inspectSignOutReview(appContext) }
                .getOrElse { failure ->
                    SignOutReview(
                        canVerify = false,
                        readError = failure.message ?: failure.javaClass.simpleName,
                    )
                }
            if (!report.maySignOut) {
                // The new credential is never allowed to drain or read the previous
                // account's shared legacy store. Keep its files intact for the owner.
                api.signOut()
                throw IOException(
                    "This phone still has work saved for another account. Sign in to that account " +
                        "and sync it before switching accounts, or keep using it on this phone.",
                )
            }
            SyncScheduler.cancel(appContext)
            clearLocalAccountData()
            rememberStorageScope(account, currentScope)
        }
    }

    private fun rememberStorageScope(account: AuthAccount, scope: String = storageScope(account, api.serverUrl)) {
        if (!accountStoragePreferences.edit().putString("owner_scope", scope).commit()) {
            throw IOException("Could not safely associate this phone's saved work with the signed-in account.")
        }
    }

    private fun storageScope(account: AuthAccount, serverUrl: String): String {
        val canonical = "${serverUrl.trim().trimEnd('/').lowercase(java.util.Locale.ROOT)}|" +
            account.subject.trim().lowercase(java.util.Locale.ROOT)
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }

    private suspend fun clearLocalAccountData() = withContext(Dispatchers.IO) {
        recentlyLoadedHikes.clear()
        recentlyLoadedSpeciesIndexes.clear()
        recentlyLoadedSpeciesDetails.clear()
        OfflineDatabase.get(appContext).clearAllTables()
        listOf(
            cacheDirectory,
            File(appContext.filesDir, "field-photos"),
            File(appContext.filesDir, "field-routes"),
            File(appContext.filesDir, "tracking/routes"),
        ).forEach { directory ->
            directory.listFiles().orEmpty().forEach(File::deleteRecursively)
        }
        cacheDirectory.mkdirs()
        appContext.getSharedPreferences("hikejournal_sync", Context.MODE_PRIVATE).edit().clear().apply()
    }

    suspend fun loadCompanionConfig(): CompanionConfig = api.getCompanionConfig()

    suspend fun updateConnection(serverUrl: String, pairingKey: String): SignOutReview? {
        val previousServer = api.serverUrl.trim().trimEnd('/').lowercase(java.util.Locale.ROOT)
        val nextServer = serverUrl.trim().trimEnd('/').lowercase(java.util.Locale.ROOT)
        if (previousServer != nextServer) {
            return AccountSignOutTransition.run {
                val review = runCatching { inspectSignOutReview(appContext) }
                    .getOrElse { failure ->
                        SignOutReview(
                            canVerify = false,
                            readError = failure.message ?: failure.javaClass.simpleName,
                        )
                    }
                if (!review.maySignOut) return@run review
                val account = api.authAccount
                SyncScheduler.cancel(appContext)
                api.signOut()
                api.serverUrl = serverUrl
                api.pairingKey = pairingKey
                clearLocalAccountData()
                account?.let { rememberStorageScope(it, storageScope(it, api.serverUrl)) }
                clearRecentLoads()
                null
            }
        }
        api.serverUrl = serverUrl
        api.pairingKey = pairingKey
        clearRecentLoads()
        SyncScheduler.schedule(appContext)
        return null
    }

    private fun clearRecentLoads() {
        recentlyLoadedHikes.clear()
        recentlyLoadedSpeciesIndexes.clear()
        recentlyLoadedSpeciesDetails.clear()
    }

    suspend fun loadHikes(): LoadResult<List<Hike>> {
        val resultAttempt = runCatching {
            loadWithCache(
                cacheFile = File(cacheDirectory, "hikes.json"),
                fetch = api::getHikesJson,
                parse = ::parseHikes,
            )
        }
        val cachedDetails = loadCachedHikeFiles()
        val result = resultAttempt.getOrElse { networkError ->
            if (cachedDetails.none { it.isLocalDraft }) throw networkError
            LoadResult(emptyList(), fromCache = true)
        }
        val hikes = result.value.associateBy { it.id }.toMutableMap()
        cachedDetails.forEach { cached ->
            when {
                result.fromCache && (cached.isLocalDraft || cached.hike.id in hikes) -> {
                    // A detail cache is newer than a stale list cache after an offline edit.
                    hikes[cached.hike.id] = mergeCachedHikeDetail(
                        archive = hikes[cached.hike.id],
                        detail = cached.hike,
                    )
                }
                cached.isLocalDraft -> hikes.putIfAbsent(cached.hike.id, cached.hike)
                cached.hike.id in hikes -> {
                    hikes[cached.hike.id] = restoreMatchingCachedCover(
                        archive = hikes.getValue(cached.hike.id),
                        detail = cached.hike,
                    )
                }
            }
        }
        if (!result.fromCache) {
            repairMissingSelectedCovers(hikes)
            clearVerifiedLocalDraftMarkers(result.value.mapTo(mutableSetOf()) { it.id })
        }
        return result.copy(value = fieldQueue.overlayHikes(hikes.values.toList()))
    }

    private suspend fun repairMissingSelectedCovers(hikes: MutableMap<String, Hike>) = coroutineScope {
        val repairs = hikes.values
            .filter { hike -> hike.coverPhotoId != null && hike.coverUrl.isBlank() }
            .map { archive ->
                async {
                    val detail = runCatching { parseHike(api.getHikeJson(archive.id)) }.getOrNull()
                    archive.id to detail?.let { restoreMatchingCachedCover(archive, it) }
                }
            }
            .map { request -> request.await() }
        repairs.forEach { (hikeId, repaired) ->
            if (repaired == null || repaired.coverUrl.isBlank()) return@forEach
            hikes[hikeId] = repaired
            cacheHikeCover(appContext, hikeId, repaired.coverPhotoId, repaired.coverUrl)
        }
    }

    /**
     * Returns the last archive snapshot without waiting for the companion service.
     *
     * The archive list is intentionally separate from [loadHikes]: callers can show this
     * immediately at launch, then use [loadHikes] to revalidate it in the background.
     */
    suspend fun loadCachedHikes(): List<Hike>? {
        val archiveCache = File(cacheDirectory, "hikes.json")
        val cachedList = journalCacheMutex.withMeasuredLock("read:${cacheMetricName(archiveCache)}") {
            val readStarted = PerformanceTrace.start()
            withContext(Dispatchers.IO) {
                archiveCache
                    .takeIf(File::exists)
                    ?.readText()
                    ?.takeIf(String::isNotBlank)
            }.also {
                PerformanceTrace.recordSince("cache_read ${cacheMetricName(archiveCache)}", readStarted)
            }
        }?.let { json ->
            val parseStarted = PerformanceTrace.start()
            withContext(Dispatchers.Default) { parseHikes(json) }.also {
                PerformanceTrace.recordSince("cache_parse ${cacheMetricName(archiveCache)}", parseStarted)
            }
        }
        val cachedDetails = loadCachedHikeFiles()
        if (cachedList == null && cachedDetails.none { it.isLocalDraft }) return null

        val hikes = cachedList.orEmpty().associateBy { it.id }.toMutableMap()
        cachedDetails.forEach { cached ->
            // A detail cache is newer than the archive snapshot after an offline edit.
            if (cached.isLocalDraft || cached.hike.id in hikes) {
                hikes[cached.hike.id] = mergeCachedHikeDetail(
                    archive = hikes[cached.hike.id],
                    detail = cached.hike,
                )
            }
        }
        return fieldQueue.overlayHikes(hikes.values.toList())
    }

    val selectedLocationStateCode: String? get() = locationLibraryPreferences.selectedStateCode()

    fun selectLocationState(stateCode: String) {
        locationLibraryPreferences.setSelectedStateCode(stateCode)
    }

    fun loadFieldChecklists(): List<FieldChecklist> =
        fieldChecklistPreferences.load(fieldChecklistOwnerScope())

    fun saveFieldChecklists(checklists: List<FieldChecklist>): List<FieldChecklist> =
        fieldChecklistPreferences.save(fieldChecklistOwnerScope(), checklists)

    fun loadUnassignedFieldChecklists(): List<FieldChecklist> =
        fieldChecklistPreferences.loadUnassignedLocal()

    fun unassignedFieldChecklistsNeedReview(): Boolean =
        fieldChecklistPreferences.unassignedLocalHasMalformedData()

    fun beginUnassignedFieldChecklistAdoption(checklists: List<FieldChecklist>) {
        fieldChecklistPreferences.beginLocalAdoption(fieldChecklistOwnerScope(), checklists)
    }

    fun hasPendingUnassignedFieldChecklistAdoption(): Boolean =
        fieldChecklistPreferences.pendingLocalAdoption(fieldChecklistOwnerScope()) != null

    suspend fun syncFieldChecklists(): FieldChecklistSyncResult {
        val owner = fieldChecklistOwnerScope()
        val local = fieldChecklistPreferences.load(owner)
        if (api.authAccount == null) return FieldChecklistSyncResult(local)

        val migrationFinished = fieldChecklistPreferences.migrationComplete(owner)
        val localAdoption = fieldChecklistPreferences.pendingLocalAdoption(owner)
        if (localAdoption != null && fieldChecklistPreferences.unassignedLocalHasMalformedData()) {
            return FieldChecklistSyncResult(
                local,
                "Some older local checklist data needs review. Its original copy is preserved on this phone.",
            )
        }
        val migrationSource = if (migrationFinished) emptyList() else {
            fieldChecklistPreferences.preserveMigrationSnapshot(owner)
            fieldChecklistPreferences.loadMigrationSnapshot(owner)
        }
        if (!migrationFinished) fieldChecklistPreferences.queueInitialImport(owner, local)

        val pending = fieldChecklistPreferences.pendingOperations(owner)
        var operationResults = emptyList<JSONObject>()
        if (pending.length() > 0) {
            val response = JSONObject(api.syncFieldChecklistsJson(pending))
            val results = response.optJSONArray("results") ?: JSONArray()
            operationResults = buildList {
                repeat(results.length()) { index -> results.optJSONObject(index)?.let(::add) }
            }
            fieldChecklistPreferences.acknowledgeOperations(
                owner,
                operationResults.mapNotNull { it.optString("operation_id").takeIf(String::isNotBlank) }.toSet(),
            )
        }

        val remoteJson = JSONObject(api.getFieldChecklistsJson())
        val remote = parseSyncedFieldChecklists(remoteJson)
        if (!migrationFinished && (
                fieldChecklistPreferences.migrationSnapshotHasMalformedData(owner) ||
                    !migrationMatches(migrationSource, remote) ||
                    localAdoption != null && !migrationMatches(localAdoption, remote)
                )
        ) {
            return FieldChecklistSyncResult(
                local,
                "Some older checklist data needs review. The original copy is preserved on this phone.",
            )
        }
        if (!migrationFinished) fieldChecklistPreferences.markMigrationComplete(owner)
        if (localAdoption != null) fieldChecklistPreferences.finishLocalAdoption(owner)

        val renameConflicts = operationResults.filter { result ->
            result.optString("status") == "conflict" &&
                result.optJSONObject("list") != null &&
                result.optJSONObject("list")?.isNull("deleted_at") == true
        }
        val unresolvedConflicts = operationResults.any { result ->
            result.optString("status") in setOf("deleted", "missing_parent", "duplicate_reference") ||
                result.optString("status") == "conflict" && result.optJSONObject("entry") != null ||
                result.optString("status") == "conflict" && result.optJSONObject("list")?.isNull("deleted_at") == false
        }
        if (unresolvedConflicts) fieldChecklistPreferences.preserveConflictSnapshot(owner, local)
        val conflictIds = renameConflicts.mapNotNull { it.optJSONObject("list")?.optString("id") }.toSet()
        val conflictCopies = local
            .filter { it.id in conflictIds }
            .map { checklist ->
                checklist.copy(
                    id = UUID.randomUUID().toString(),
                    title = "${checklist.title} · offline copy",
                    revision = 1,
                    entries = checklist.entries.map { entry ->
                        entry.copy(id = UUID.randomUUID().toString(), revision = 1)
                    },
                )
            }
        fieldChecklistPreferences.saveSynced(owner, remote)
        if (conflictCopies.isNotEmpty()) {
            val merged = remote + conflictCopies
            val queued = fieldChecklistPreferences.save(owner, merged)
            return FieldChecklistSyncResult(
                queued,
                "A competing checklist edit was kept as an offline copy. Review and rename it when convenient.",
            )
        }
        return FieldChecklistSyncResult(
            remote,
            if (unresolvedConflicts) "A checklist changed or was removed on another device. Your phone's version is preserved for review." else null,
        )
    }

    suspend fun searchFieldChecklistSpecies(query: String): List<FieldChecklistSpeciesResult> =
        fieldChecklistSpeciesSearch.search(query)

    fun cachedInatUpdateJob(): InatUpdateJob? =
        inatUpdatePreferences.getString(inatJobKey(), null)?.let(::parseInatUpdateJob)

    fun cachedSecondLook(): SecondLookSnapshot? =
        inatUpdatePreferences.getString(secondLookSnapshotKey(), null)?.let { raw ->
            runCatching { parseSecondLookSnapshot(raw) }.getOrNull()
        }

    fun pendingSecondLookOperationCount(): Int =
        runCatching { JSONArray(inatUpdatePreferences.getString(secondLookOperationsKey(), "[]")).length() }
            .getOrDefault(0)

    fun cachedBlindSpots(): BlindSpotsSnapshot? =
        inatUpdatePreferences.getString(blindSpotsSnapshotKey(), null)?.let { raw ->
            runCatching { parseBlindSpotsSnapshot(raw) }.getOrNull()
        }

    fun cachedTrailMedalHistory(): TrailMedalHistory? =
        inatUpdatePreferences.getString(trailMedalHistoryKey(), null)?.let { raw ->
            runCatching { parseTrailMedalHistory(raw) }.getOrNull()
        }

    suspend fun loadTrailMedalHistory(): TrailMedalHistory? {
        if (api.authAccount == null) return cachedTrailMedalHistory()
        return try {
            api.getTrailMedalsJson() // Read-only inference is the dry-run preview.
            api.reconcileTrailMedalsJson(dryRun = false)
            api.getTrailMedalsJson().also {
                inatUpdatePreferences.edit().putString(trailMedalHistoryKey(), it).apply()
            }.let(::parseTrailMedalHistory)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            cachedTrailMedalHistory()
        }
    }

    fun cachedYearbook(periodType: String, periodStart: String): YearbookSnapshot? =
        inatUpdatePreferences.getString(yearbookKey(periodType, periodStart), null)?.let { raw ->
            runCatching { parseYearbookSnapshot(raw) }.getOrNull()
        }

    suspend fun loadYearbook(periodType: String, periodStart: String): YearbookSnapshot? {
        val cached = cachedYearbook(periodType, periodStart)
        if (api.authAccount == null) return cached
        val pendingKey = yearbookPendingKey(periodType, periodStart)
        val pending = inatUpdatePreferences.getString(pendingKey, null)
        if (pending != null) {
            runCatching {
                val row = JSONObject(pending)
                api.saveYearbookEditsJson(
                    periodType = periodType,
                    periodStart = periodStart,
                    coverPhotoId = row.optString("cover_photo_id").takeIf { !row.isNull("cover_photo_id") && it.isNotBlank() && it != "null" },
                    hiddenPhotoIds = row.optJSONArray("hidden_photo_ids")?.let { values ->
                        List(values.length()) { values.optString(it) }
                    }.orEmpty(),
                    note = row.optString("note"),
                )
            }.onSuccess { inatUpdatePreferences.edit().remove(pendingKey).apply() }
        }
        return try {
            api.getYearbookJson(periodType, periodStart).also {
                inatUpdatePreferences.edit().putString(yearbookKey(periodType, periodStart), it).apply()
            }.let(::parseYearbookSnapshot)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            cached
        }
    }

    suspend fun saveYearbookEdits(
        snapshot: YearbookSnapshot,
        coverPhotoId: String?,
        hiddenPhotoIds: List<String>,
        note: String,
    ): YearbookSnapshot {
        val hidden = hiddenPhotoIds.distinct()
        val pendingKey = yearbookPendingKey(snapshot.periodType, snapshot.periodStart)
        val body = JSONObject()
            .put("cover_photo_id", coverPhotoId ?: JSONObject.NULL)
            .put("hidden_photo_ids", JSONArray(hidden))
            .put("note", note.take(500))
        // Commit the offline edit before attempting the request, so a process exit
        // cannot lose the user's editorial changes.
        inatUpdatePreferences.edit().putString(pendingKey, body.toString()).commit()
        val allPhotos = (snapshot.photos + snapshot.hiddenPhotos).distinctBy { it.photoId }
        val visiblePhotos = allPhotos.filterNot { it.photoId in hidden }
        val hiddenPhotos = allPhotos.filter { it.photoId in hidden }
        val effectiveCover = coverPhotoId?.takeIf { id -> visiblePhotos.any { it.photoId == id } }
            ?: visiblePhotos.firstOrNull()?.photoId
        val edited = snapshot.copy(
            coverPhotoId = effectiveCover,
            coverNote = note.take(500),
            hiddenPhotoIds = hidden,
            photos = visiblePhotos,
            hiddenPhotos = hiddenPhotos,
        )
        fun photoJson(photo: YearbookPhoto) = JSONObject()
            .put("photo_id", photo.photoId)
            .put("date", photo.date)
            .put("common_name", photo.commonName)
            .put("scientific_name", photo.scientificName)
            .put("caption", photo.caption)
            .put("url", photo.url)
        inatUpdatePreferences.getString(yearbookKey(snapshot.periodType, snapshot.periodStart), null)?.let { raw ->
            runCatching {
                val root = JSONObject(raw)
                val cover = JSONObject()
                    .put("photo_id", effectiveCover ?: JSONObject.NULL)
                    .put("note", note.take(500))
                    .put("photo", visiblePhotos.firstOrNull { it.photoId == effectiveCover }?.let(::photoJson) ?: JSONObject.NULL)
                root.put("cover", cover)
                    .put("hidden_photo_ids", JSONArray(hidden))
                    .put("photos", JSONArray().apply { visiblePhotos.forEach { put(photoJson(it)) } })
                    .put("hidden_photos", JSONArray().apply { hiddenPhotos.forEach { put(photoJson(it)) } })
                inatUpdatePreferences.edit().putString(yearbookKey(snapshot.periodType, snapshot.periodStart), root.toString()).apply()
            }
        }
        return runCatching {
            api.saveYearbookEditsJson(snapshot.periodType, snapshot.periodStart, effectiveCover, hidden, note)
            val refreshed = api.getYearbookJson(snapshot.periodType, snapshot.periodStart)
            inatUpdatePreferences.edit()
                .putString(yearbookKey(snapshot.periodType, snapshot.periodStart), refreshed)
                .remove(pendingKey)
                .apply()
            parseYearbookSnapshot(refreshed)
        }.getOrElse { error ->
            if (error is kotlinx.coroutines.CancellationException) throw error
            edited
        }
    }

    suspend fun loadBlindSpots(): BlindSpotsSnapshot {
        syncSecondLookOperations()
        return try {
            api.getBlindSpotsJson().also {
                inatUpdatePreferences.edit().putString(blindSpotsSnapshotKey(), it).apply()
            }.let(::parseBlindSpotsSnapshot)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            cachedBlindSpots() ?: throw error
        }
    }

    suspend fun updateBlindSpotAction(subjectKey: String, action: String, snoozedUntil: String? = null) {
        enqueueSecondLookOperation(JSONObject()
            .put("kind", "blind_spot_action")
            .put("subject_key", subjectKey)
            .put("action", action)
            .put("snoozed_until", snoozedUntil ?: JSONObject.NULL))
        updateCachedBlindSpotAction(subjectKey)
        syncSecondLookOperations()
    }

    suspend fun updatePhotoViewReview(photoId: String, checked: Boolean, viewTags: List<String>) {
        enqueueSecondLookOperation(JSONObject()
            .put("kind", "photo_review")
            .put("photo_id", photoId)
            .put("checked", checked)
            .put("view_tags", JSONArray(viewTags.distinct())))
        updateCachedPhotoViewReview(photoId, checked, viewTags.distinct())
        syncSecondLookOperations()
    }

    suspend fun loadSecondLook(): SecondLookSnapshot {
        syncSecondLookOperations()
        return try {
            api.getSecondLookJson().also {
                inatUpdatePreferences.edit().putString(secondLookSnapshotKey(), it).apply()
            }.let(::parseSecondLookSnapshot)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            cachedSecondLook() ?: throw error
        }
    }

    suspend fun decideSecondLook(candidate: SecondLookCandidate, decision: String, question: String = "") {
        val operationId = UUID.randomUUID().toString()
        enqueueSecondLookOperation(JSONObject()
            .put("kind", "decision")
            .put("candidate_id", candidate.id)
            .put("operation_id", operationId)
            .put("expected_revision", candidate.relatedRevision ?: JSONObject.NULL)
            .put("decision", decision)
            .put("question", question))
        inatUpdatePreferences.edit().putString(
            secondLookSnapshotKey(),
            runCatching {
                val root = JSONObject(inatUpdatePreferences.getString(secondLookSnapshotKey(), null) ?: "{}")
                val rows = root.optJSONArray("candidates") ?: JSONArray()
                val next = JSONArray()
                repeat(rows.length()) { index ->
                    val row = rows.optJSONObject(index) ?: return@repeat
                    if (row.optString("id") != candidate.id) next.put(row)
                }
                root.put("candidates", next).toString()
            }.getOrNull() ?: "{}",
        ).apply()
        syncSecondLookOperations()
    }

    suspend fun createResearchQuestion(
        question: String,
        photoId: String,
        observationId: String?,
        hikeId: String?,
        withdrawConfirmation: Boolean,
    ) {
        enqueueSecondLookOperation(JSONObject()
            .put("kind", "create")
            .put("operation_id", UUID.randomUUID().toString())
            .put("question_id", UUID.randomUUID().toString())
            .put("question", question)
            .put("photo_id", photoId)
            .put("observation_id", observationId ?: JSONObject.NULL)
            .put("hike_id", hikeId ?: JSONObject.NULL)
            .put("withdraw_confirmation", withdrawConfirmation))
        syncSecondLookOperations()
    }

    suspend fun updateResearchQuestion(
        questionId: String,
        action: String,
        photoId: String? = null,
        note: String = "",
        snoozedUntil: String? = null,
    ) {
        enqueueSecondLookOperation(JSONObject()
            .put("kind", "update")
            .put("operation_id", UUID.randomUUID().toString())
            .put("question_id", questionId)
            .put("action", action)
            .put("photo_id", photoId ?: JSONObject.NULL)
            .put("note", note)
            .put("snoozed_until", snoozedUntil ?: JSONObject.NULL))
        syncSecondLookOperations()
    }

    suspend fun syncSecondLookOperations() {
        if (api.authAccount == null) return
        val key = secondLookOperationsKey()
        val queued = runCatching { JSONArray(inatUpdatePreferences.getString(key, "[]")) }.getOrNull() ?: JSONArray()
        val remaining = JSONArray()
        repeat(queued.length()) { index ->
            val operation = queued.optJSONObject(index) ?: return@repeat
            try {
                when (operation.optString("kind")) {
                    "decision" -> api.decideSecondLookJson(SecondLookDecision(
                        candidateId = operation.optString("candidate_id"),
                        operationId = operation.optString("operation_id"),
                        expectedRevision = operation.optString("expected_revision").takeIf(String::isNotBlank),
                        decision = operation.optString("decision"),
                        question = operation.optString("question"),
                    ))
                    "create" -> api.createResearchQuestionJson(
                        operationId = operation.optString("operation_id"),
                        questionId = operation.optString("question_id"),
                        question = operation.optString("question"),
                        photoId = operation.optString("photo_id").takeIf(String::isNotBlank),
                        observationId = operation.optString("observation_id").takeIf(String::isNotBlank),
                        hikeId = operation.optString("hike_id").takeIf(String::isNotBlank),
                        withdrawConfirmation = operation.optBoolean("withdraw_confirmation"),
                    )
                    "update" -> api.updateResearchQuestionJson(
                        questionId = operation.optString("question_id"),
                        operationId = operation.optString("operation_id"),
                        action = operation.optString("action"),
                        photoId = operation.optString("photo_id").takeIf(String::isNotBlank),
                        note = operation.optString("note"),
                        snoozedUntil = operation.optString("snoozed_until").takeIf(String::isNotBlank),
                    )
                    "blind_spot_action" -> api.updateBlindSpotActionJson(
                        subjectKey = operation.optString("subject_key"),
                        action = operation.optString("action"),
                        snoozedUntil = operation.optString("snoozed_until").takeUnless { it.isBlank() || it == "null" },
                    )
                    "photo_review" -> {
                        val tags = operation.optJSONArray("view_tags") ?: JSONArray()
                        api.updatePhotoViewReviewJson(
                            photoId = operation.optString("photo_id"),
                            checked = operation.optBoolean("checked"),
                            viewTags = List(tags.length()) { tagIndex -> tags.optString(tagIndex) },
                        )
                    }
                    else -> remaining.put(operation)
                }
            } catch (error: ApiException) {
                if (error.statusCode !in setOf(404, 409)) remaining.put(operation)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                remaining.put(operation)
                return@repeat
            }
        }
        inatUpdatePreferences.edit().putString(key, remaining.toString()).apply()
    }

    private fun enqueueSecondLookOperation(operation: JSONObject) {
        val key = secondLookOperationsKey()
        val current = runCatching { JSONArray(inatUpdatePreferences.getString(key, "[]")) }.getOrNull() ?: JSONArray()
        val kind = operation.optString("kind")
        val identity = when (kind) {
            "blind_spot_action" -> operation.optString("subject_key")
            "photo_review" -> operation.optString("photo_id")
            "decision" -> operation.optString("candidate_id")
            else -> ""
        }
        val remaining = JSONArray()
        repeat(current.length()) { index ->
            val existing = current.optJSONObject(index) ?: return@repeat
            val existingIdentity = when (kind) {
                "blind_spot_action" -> existing.optString("subject_key")
                "photo_review" -> existing.optString("photo_id")
                "decision" -> existing.optString("candidate_id")
                else -> ""
            }
            if (existing.optString("kind") != kind || identity.isBlank() || existingIdentity != identity) {
                remaining.put(existing)
            }
        }
        remaining.put(operation)
        inatUpdatePreferences.edit().putString(key, remaining.toString()).apply()
    }

    private fun updateCachedBlindSpotAction(subjectKey: String) {
        val key = blindSpotsSnapshotKey()
        val raw = inatUpdatePreferences.getString(key, null) ?: return
        runCatching {
            val root = JSONObject(raw)
            val rows = root.optJSONArray("suggestions") ?: JSONArray()
            val remaining = JSONArray()
            repeat(rows.length()) { index ->
                val row = rows.optJSONObject(index) ?: return@repeat
                if (row.optString("subject_key") != subjectKey) remaining.put(row)
            }
            root.put("suggestions", remaining)
            inatUpdatePreferences.edit().putString(key, root.toString()).apply()
        }
    }

    private fun updateCachedPhotoViewReview(photoId: String, checked: Boolean, tags: List<String>) {
        val key = blindSpotsSnapshotKey()
        val raw = inatUpdatePreferences.getString(key, null) ?: return
        runCatching {
            val root = JSONObject(raw)
            val rows = root.optJSONArray("suggestions") ?: JSONArray()
            repeat(rows.length()) { index ->
                val suggestion = rows.optJSONObject(index) ?: return@repeat
                val photos = suggestion.optJSONArray("photos") ?: JSONArray()
                repeat(photos.length()) { photoIndex ->
                    val photo = photos.optJSONObject(photoIndex) ?: return@repeat
                    if (photo.optString("id") == photoId) {
                        photo.put("checked", checked).put("view_tags", JSONArray(tags))
                    }
                }
            }
            inatUpdatePreferences.edit().putString(key, root.toString()).apply()
        }
    }

    suspend fun startInatUpdateCheck(): InatUpdateJob {
        syncInatUpdateDecisions()
        return saveInatUpdateJob(api.startInatUpdateCheckJson())
    }

    suspend fun continueInatUpdateCheck(jobId: String): InatUpdateJob {
        syncInatUpdateDecisions()
        return saveInatUpdateJob(api.continueInatUpdateCheckJson(jobId))
    }

    suspend fun decideInatUpdate(
        item: InatUpdateItem,
        decision: String,
        jobId: String,
    ): InatUpdateJob? {
        val operationId = UUID.randomUUID().toString()
        val updated = try {
            api.decideInatUpdateJson(jobId, item.observationId, operationId, decision)
            val updated = api.getInatUpdateCheckJson(jobId)
            saveInatUpdateJob(updated)
        } catch (error: ApiException) {
            if (error.statusCode in 400..499 && error.statusCode !in setOf(401, 408, 429)) throw error
            enqueueInatDecision(jobId, item.observationId, operationId, decision)
            markCachedInatDecision(item.observationId, decision)
        } catch (_: IOException) {
            enqueueInatDecision(jobId, item.observationId, operationId, decision)
            markCachedInatDecision(item.observationId, decision)
        }
        if (decision == "accept") invalidateSpeciesCaches()
        return updated
    }

    suspend fun syncInatUpdateDecisions() {
        if (api.authAccount == null) return
        val key = inatDecisionQueueKey()
        val queued = runCatching { JSONArray(inatUpdatePreferences.getString(key, "[]")) }.getOrNull() ?: JSONArray()
        val remaining = JSONArray()
        repeat(queued.length()) { index ->
            val operation = queued.optJSONObject(index) ?: return@repeat
            try {
                api.decideInatUpdateJson(
                    operation.optString("job_id"),
                    operation.optString("observation_id"),
                    operation.optString("operation_id"),
                    operation.optString("decision"),
                )
                val jobId = operation.optString("job_id")
                if (jobId.isNotBlank()) {
                    runCatching { saveInatUpdateJob(api.getInatUpdateCheckJson(jobId)) }
                }
            } catch (error: ApiException) {
                if (error.statusCode == 409 || error.statusCode == 404) {
                    val jobId = operation.optString("job_id")
                    if (jobId.isNotBlank()) runCatching { saveInatUpdateJob(api.getInatUpdateCheckJson(jobId)) }
                } else {
                    remaining.put(operation)
                    return@repeat
                }
            } catch (_: IOException) {
                remaining.put(operation)
                return@repeat
            }
        }
        inatUpdatePreferences.edit().putString(key, remaining.toString()).apply()
    }

    fun pendingInatUpdateDecisionCount(): Int =
        runCatching { JSONArray(inatUpdatePreferences.getString(inatDecisionQueueKey(), "[]")).length() }.getOrDefault(0)

    private fun enqueueInatDecision(jobId: String, observationId: String, operationId: String, decision: String) {
        val key = inatDecisionQueueKey()
        val current = runCatching { JSONArray(inatUpdatePreferences.getString(key, "[]")) }.getOrNull() ?: JSONArray()
        current.put(JSONObject()
            .put("job_id", jobId)
            .put("observation_id", observationId)
            .put("operation_id", operationId)
            .put("decision", decision))
        inatUpdatePreferences.edit().putString(key, current.toString()).apply()
    }

    private fun markCachedInatDecision(observationId: String, decision: String): InatUpdateJob? {
        val raw = inatUpdatePreferences.getString(inatJobKey(), null) ?: return null
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val rows = root.optJSONArray("results") ?: JSONArray()
        val next = JSONArray()
        repeat(rows.length()) { index ->
            val item = rows.optJSONObject(index) ?: return@repeat
            if (item.optString("observation_id") != observationId || decision == "keep_mine") {
                next.put(item)
            } else if (decision == "review_later") {
                item.put("state", "review_later")
                next.put(item)
            } else {
                item.put("state", "pending_accept")
                next.put(item)
            }
        }
        root.put("results", next)
        return saveInatUpdateJob(root.toString())
    }

    private fun saveInatUpdateJob(raw: String): InatUpdateJob {
        inatUpdatePreferences.edit().putString(inatJobKey(), raw).apply()
        return parseInatUpdateJob(raw) ?: throw IOException("The iNaturalist update check returned invalid data.")
    }

    private fun parseInatUpdateJob(raw: String): InatUpdateJob? = runCatching {
        val root = JSONObject(raw)
        val results = root.optJSONArray("results") ?: JSONArray()
        val items = buildList {
            repeat(results.length()) { index ->
                val row = results.optJSONObject(index) ?: return@repeat
                val local = row.optJSONObject("local") ?: JSONObject()
                val remote = row.optJSONObject("inat")
                val grouped = row.optJSONArray("grouped_local_records") ?: JSONArray()
                val groupedPhotos = buildList {
                    repeat(grouped.length()) { groupIndex ->
                        val entry = grouped.optJSONObject(groupIndex) ?: return@repeat
                        val photoId = entry.optString("photo_id")
                        if (photoId.isNotBlank()) add(InatGroupedPhoto(photoId, entry.optString("photo_url")))
                    }
                }
                add(InatUpdateItem(
                    observationId = row.optString("observation_id"),
                    inatObservationId = row.optLong("inat_observation_id"),
                    state = row.optString("state", "open"),
                    changeKind = row.optString("change_kind", "different_taxon"),
                    photoId = row.optString("photo_id"),
                    photoUrl = row.optString("photo_url"),
                    outingTitle = row.optString("outing_title", "Everyday sightings"),
                    outingDate = row.optString("outing_date"),
                    local = InatUpdateLocal(
                        taxonId = local.optLong("taxon_id").takeIf { !local.isNull("taxon_id") },
                        commonName = local.optString("common_name"),
                        scientificName = local.optString("scientific_name"),
                        rank = local.optString("rank"),
                        updatedAt = local.optString("updated_at"),
                    ),
                    inat = remote?.let { value -> InatUpdateTaxon(
                        taxonId = value.optLong("taxon_id"),
                        commonName = value.optString("common_name"),
                        scientificName = value.optString("scientific_name"),
                        rank = value.optString("rank"),
                        communityTaxonId = value.optLong("community_taxon_id").takeIf { !value.isNull("community_taxon_id") },
                        qualityGrade = value.optString("quality_grade"),
                        observationUpdatedAt = value.optString("observation_updated_at"),
                        uri = value.optString("uri"),
                    ) },
                    groupedPhotoIds = buildList {
                        repeat(grouped.length()) { groupIndex ->
                            grouped.optJSONObject(groupIndex)?.optString("photo_id")
                                ?.takeIf(String::isNotBlank)?.let(::add)
                        }
                    },
                    groupedPhotos = groupedPhotos,
                ))
            }
        }
        InatUpdateJob(
            id = root.optString("id"),
            status = root.optString("status", "running"),
            checkedCount = root.optInt("checked_count"),
            totalCount = root.optInt("total_count"),
            lastSuccessfulCheckAt = root.optString("last_successful_check_at").takeUnless {
                root.isNull("last_successful_check_at") || it.isBlank() || it == "null"
            },
            error = root.optString("error").takeIf { !root.isNull("error") && it.isNotBlank() },
            results = items,
        )
    }.getOrNull()

    private fun inatUpdateStorageScope(): String =
        accountStoragePreferences.getString("owner_scope", null) ?: fieldChecklistOwnerScope()

    private fun inatJobKey() = "job:${inatUpdateStorageScope()}"
    private fun inatDecisionQueueKey() = "decisions:${inatUpdateStorageScope()}"
    private fun secondLookSnapshotKey() = "second-look:${inatUpdateStorageScope()}"
    private fun secondLookOperationsKey() = "second-look-operations:${inatUpdateStorageScope()}"
    private fun blindSpotsSnapshotKey() = "blind-spots:${inatUpdateStorageScope()}"
    private fun trailMedalHistoryKey() = "trail-medal-history:${inatUpdateStorageScope()}"

    private fun yearbookKey(periodType: String, periodStart: String) =
        "yearbook:" + inatUpdateStorageScope() + ":" + periodType + ":" + periodStart

    private fun yearbookPendingKey(periodType: String, periodStart: String) =
        "yearbook-pending:" + inatUpdateStorageScope() + ":" + periodType + ":" + periodStart

    private fun fieldChecklistOwnerScope(): String =
        api.authAccount?.subject?.takeIf(String::isNotBlank) ?: "local"

    private fun parseSyncedFieldChecklists(root: JSONObject): List<FieldChecklist> {
        val rows = root.optJSONArray("checklists") ?: return emptyList()
        return buildList {
            repeat(rows.length()) { rowIndex ->
                val row = rows.optJSONObject(rowIndex) ?: return@repeat
                if (!row.isNull("deleted_at")) return@repeat
                val id = row.optString("id").trim()
                val title = row.optString("title").trim()
                val kind = FieldChecklistKind.fromStorageValue(row.optString("kind")) ?: return@repeat
                if (id.isBlank() || title.isBlank()) return@repeat
                val entriesJson = row.optJSONArray("entries") ?: JSONArray()
                val entries = buildList {
                    repeat(entriesJson.length()) { entryIndex ->
                        val entry = entriesJson.optJSONObject(entryIndex) ?: return@repeat
                        if (!entry.isNull("deleted_at")) return@repeat
                        val referenceId = entry.optString("reference_id").trim()
                        val name = entry.optString("name").trim()
                        val entryId = entry.optString("id").trim()
                        if (referenceId.isBlank() || name.isBlank() || entryId.isBlank()) return@repeat
                        add(
                            FieldChecklistEntry(
                                referenceId = referenceId,
                                name = name,
                                scientificName = entry.optString("scientific_name"),
                                taxonId = entry.optLong("taxon_id").takeIf { !entry.isNull("taxon_id") && it > 0 },
                                id = entryId,
                                revision = entry.optLong("revision", 1),
                            ),
                        )
                    }
                }
                add(FieldChecklist(id, title, kind, entries, row.optLong("revision", 1)))
            }
        }
    }

    private fun migrationMatches(source: List<FieldChecklist>, remote: List<FieldChecklist>): Boolean {
        val remoteById = remote.associateBy { it.id }
        return source.all { original ->
            val found = remoteById[original.id] ?: return@all false
            if (found.kind != original.kind || found.title != original.title) return@all false
            val remoteEntries = found.entries.associateBy { it.id }
            original.entries.all { entry ->
                val foundEntry = remoteEntries[entry.id] ?: return@all false
                foundEntry.referenceId == entry.referenceId && foundEntry.name == entry.name &&
                    foundEntry.scientificName == entry.scientificName && foundEntry.taxonId == entry.taxonId
            }
        }
    }

    suspend fun loadHikeLocations(stateCode: String): LoadResult<List<HikeLocation>> = loadWithCache(
        cacheFile = File(cacheDirectory, "hike-locations-${normalizeUsStateCode(stateCode)}.json"),
        fetch = { api.getHikeLocationsJson(stateCode) },
        parse = ::parseHikeLocations,
    )

    suspend fun createHikeLocation(
        name: String,
        latitude: Double?,
        longitude: Double?,
    ): HikeLocation = parseHikeLocation(api.createHikeLocationJson(name, latitude, longitude))

    fun riverGauges(): List<RiverGauge> = riverGaugePreferences.gauges()

    fun setRiverGaugeEnabled(siteId: String, enabled: Boolean) {
        riverGaugePreferences.setEnabled(siteId, enabled)
    }

    suspend fun addRiverGauge(value: String): RiverGauge {
        val gauge = outdoorConditions.resolveGauge(value)
        riverGaugePreferences.addCustom(gauge)
        return gauge.copy(enabled = true)
    }

    fun addDiscoveredRiverGauge(gauge: RiverGauge): RiverGauge {
        val existing = riverGaugePreferences.gauges().firstOrNull { it.siteId == gauge.siteId }
        if (existing == null) riverGaugePreferences.addCustom(gauge) else riverGaugePreferences.setEnabled(gauge.siteId, true)
        return (existing ?: gauge).copy(enabled = true)
    }

    suspend fun findNearbyRiverGauges(location: HikeLocation): List<NearbyRiverGauge> {
        val latitude = location.latitude ?: throw IllegalArgumentException("${location.name} needs saved coordinates first.")
        val longitude = location.longitude ?: throw IllegalArgumentException("${location.name} needs saved coordinates first.")
        return outdoorConditions.findNearbyRiverGauges(latitude, longitude)
    }

    suspend fun loadBotanicalAtlas(
        placeId: String,
        year: Int? = null,
        month: Int? = null,
        taxonId: Long? = null,
        phenophase: String? = null,
        ecologyStatus: String? = null,
        offset: Int = 0,
    ): LoadResult<BotanicalAtlasSnapshot> {
        val key = "$placeId|$year|$month|$taxonId|${phenophase.orEmpty()}|${ecologyStatus.orEmpty()}|$offset"
        return loadWithCache(
            cacheFile = File(cacheDirectory, "botanical-atlas-${key.hashCode()}.json"),
            fetch = { api.getBotanicalAtlasJson(placeId, year, month, taxonId, phenophase, ecologyStatus, offset) },
            parse = ::parseBotanicalAtlas,
        )
    }

    suspend fun loadPersonalCoverage(hikeId: String): LoadResult<PersonalCoverage> = loadWithCache(
        cacheFile = File(cacheDirectory, "personal-coverage-${hikeId.hashCode()}.json"),
        fetch = { api.getPersonalCoverageJson(hikeId) },
        parse = ::parsePersonalCoverage,
    )

    fun removeRiverGauge(siteId: String) {
        riverGaugePreferences.removeCustom(siteId)
    }

    suspend fun loadPlaceProfile(
        locationId: String,
        fallbackLocation: HikeLocation? = null,
        riverPeriodDays: Int = 7,
    ): LoadResult<PlaceProfile> = coroutineScope {
        val followedGaugeIDs = riverGaugePreferences.gauges()
            .filter(RiverGauge::enabled)
            .map(RiverGauge::siteId)
        // The profile and live conditions are independent resources. Start both
        // immediately so a large journal cannot delay the weather and USGS data.
        val conditionsRequest = async {
            runCatching {
                parsePlaceConditions(
                    api.getPlaceConditionsJson(
                        locationId = locationId,
                        riverPeriodDays = riverPeriodDays,
                        followedGaugeIDs = followedGaugeIDs,
                    ),
                )
            }.getOrNull()
        }
        val baseResult = runCatching {
            loadWithCache(
                cacheFile = File(cacheDirectory, "place-${locationId.hashCode()}.json"),
                fetch = { api.getPlaceProfileJson(locationId) },
                parse = ::parsePlaceProfile,
            )
        }.getOrElse { error ->
            if (fallbackLocation == null) throw error
            LoadResult(
                genericPlaceProfile(fallbackLocation),
                fromCache = error !is ApiException || error.statusCode != 404,
            )
        }
        val profile = baseResult.value.withFallbackCoordinates(fallbackLocation)
        val conditions = conditionsRequest.await()
        baseResult.copy(
            value = profile.copy(
                forecast = conditions?.forecast,
                riverGauges = conditions?.riverGauges.orEmpty(),
                liveConditionsNotice = when {
                    profile.latitude == null || profile.longitude == null ->
                        "Add coordinates to this saved place to see its live weather forecast."
                    conditions == null -> "Live weather is temporarily unavailable."
                    else -> conditions.liveConditionsNotice
                },
            ),
        )
    }

    suspend fun loadRiverGauges(profile: PlaceProfile, riverPeriodDays: Int): List<RiverGaugeSeries> =
        coroutineScope {
            val followedGauges = riverGaugePreferences.gauges().filter(RiverGauge::enabled)
            val nearbyGauges = if (profile.latitude != null && profile.longitude != null) {
                runCatching {
                    outdoorConditions.findNearbyRiverGauges(
                        latitude = profile.latitude,
                        longitude = profile.longitude,
                        radiusMiles = NearbyWaterGaugeRadiusMiles,
                    )
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            selectRelevantWaterGauges(
                nearby = nearbyGauges,
                followed = followedGauges,
                originLatitude = profile.latitude,
                originLongitude = profile.longitude,
            )
                .map { gauge ->
                    async {
                        runCatching {
                            outdoorConditions.loadRiverGauge(
                                gauge = gauge,
                                periodDays = riverPeriodDays,
                                placeLatitude = profile.latitude,
                                placeLongitude = profile.longitude,
                            )
                        }.getOrElse { error ->
                            RiverGaugeSeries(
                                gauge = gauge,
                                periodDays = if (riverPeriodDays >= 30) 30 else 7,
                                readings = emptyList(),
                                errorMessage = error.message ?: "USGS water height is temporarily unavailable.",
                            )
                        }
                    }
                }
                .map { it.await() }
                .sortedWith(
                    compareBy<RiverGaugeSeries> { it.distanceMiles ?: Double.MAX_VALUE }
                        .thenBy { it.gauge.name.lowercase() },
                )
        }

    suspend fun loadFieldBriefing(
        locationId: String,
        targetDate: String = LocalDate.now().toString(),
        iconicTaxa: List<String> = emptyList(),
    ): LoadResult<FieldBriefing> = loadWithCache(
        cacheFile = File(
            cacheDirectory,
            "briefing-${"$locationId|$targetDate|${iconicTaxa.sorted().joinToString(",")}".hashCode()}.json",
        ),
        fetch = { api.getFieldBriefingJson(locationId, targetDate, iconicTaxa) },
        parse = ::parseFieldBriefing,
    )

    suspend fun loadHikeComparison(hikeId: String, otherHikeId: String): LoadResult<HikeComparison> =
        loadWithCache(
            cacheFile = File(cacheDirectory, "comparison-${"$hikeId|$otherHikeId".hashCode()}.json"),
            fetch = { api.getHikeComparisonJson(hikeId, otherHikeId) },
            parse = ::parseHikeComparison,
        )

    suspend fun enrichHikeWeather(hikeId: String, force: Boolean = false): WeatherSnapshot {
        val weatherJson = JSONObject(api.enrichHikeWeatherJson(hikeId, force))
        val weather = parseWeatherSnapshot(weatherJson)
            ?: throw IllegalStateException("The companion returned no weather summary.")
        journalCacheMutex.withMeasuredLock("write:hike_detail") {
            withContext(Dispatchers.IO) {
                val cacheFile = File(cacheDirectory, "hike-$hikeId.json")
                if (cacheFile.exists()) {
                    val payload = runCatching { JSONObject(cacheFile.readText()) }.getOrNull()
                    if (payload != null) {
                        payload.put("weather", weatherJson)
                        writeJsonAtomically(cacheFile, payload)
                    }
                }
            }
        }
        return weather
    }

    suspend fun createFieldMark(mark: FieldMark): FieldMark = fieldQueue.queueFieldMark(mark)

    suspend fun loadLocalFieldMarks(hikeId: String): List<FieldMark> = fieldQueue.localFieldMarks(hikeId)

    suspend fun discardRecordingFieldMarks(hikeId: String) = fieldQueue.discardRecordingFieldMarks(hikeId)

    suspend fun updateObservationNaturalHistory(
        observationId: String,
        hikeId: String?,
        confidence: String,
        phenophases: List<String>,
    ) = fieldQueue.queueNaturalHistory(observationId, hikeId, confidence, phenophases)

    suspend fun loadHike(
        hikeId: String,
        expectedPhotoCount: Int? = null,
        onProgress: ((Hike) -> Unit)? = null,
    ): LoadResult<Hike> {
        val cacheFile = File(cacheDirectory, "hike-$hikeId.json")
        return withCacheLoadLock(cacheFile) {
            try {
                val json = api.getHikeJson(hikeId)
                val payload = JSONObject(json)
                val localMarks = fieldQueue.localFieldMarks(hikeId)
                onProgress?.invoke(hydrateHikePayload(payload, hikeId, localMarks))
                val photos = JSONArray()
                val routePayload = coroutineScope {
                    val routeRequest = async { JSONObject(api.getHikeRouteJson(hikeId)) }

                    suspend fun fetchPhotoPage(offset: Int): JSONObject {
                        val startedAt = System.currentTimeMillis()
                        return JSONObject(api.getHikePhotosJson(hikeId, offset)).also { page ->
                            foodUsePreferences.recordDatasetVersion(page.edibilityDatasetVersion(), startedAt)
                            val items = page.optJSONArray("photos") ?: return@also
                            for (index in 0 until items.length()) {
                                items.optJSONObject(index)?.put(EdibilityReadStartedAt, startedAt)
                            }
                        }
                    }

                    suspend fun appendPage(page: JSONObject): Int {
                        val pagePhotos = page.optJSONArray("photos") ?: JSONArray()
                        for (index in 0 until pagePhotos.length()) photos.put(pagePhotos.getJSONObject(index))
                        payload.put("photos", photos)
                        payload.put("photo_count", photos.length())
                        onProgress?.invoke(hydrateHikePayload(payload, hikeId, localMarks))
                        return if (page.isNull("next_offset")) -1 else page.optInt("next_offset", -1)
                    }

                    val expectedOffsets = expectedPhotoPageOffsets(expectedPhotoCount)
                    var offset = if (expectedOffsets.isEmpty()) {
                        appendPage(fetchPhotoPage(0))
                    } else {
                        val pageRequests = expectedOffsets.map { pageOffset ->
                            pageOffset to async { fetchPhotoPage(pageOffset) }
                        }
                        var nextOffset = -1
                        pageRequests.forEach { (_, request) -> nextOffset = appendPage(request.await()) }
                        nextOffset
                    }
                    while (offset >= 0 && offset !in expectedOffsets) {
                        offset = appendPage(fetchPhotoPage(offset))
                    }
                    routeRequest.await()
                }
                payload.put("photos", photos)
                payload.put("photo_count", photos.length())
                if (payload.optString("cover_url").isBlank()) {
                    val coverId = payload.optString("cover_photo_id")
                    val cover = if (coverId.isNotBlank()) {
                        (0 until photos.length())
                            .asSequence()
                            .map { photos.getJSONObject(it) }
                            .firstOrNull { it.optString("id") == coverId }
                    } else {
                        if (photos.length() > 0) photos.getJSONObject(photos.length() - 1) else null
                    }
                    payload.put("cover_url", cover?.optString("url").orEmpty())
                }
                payload.put("route_segments", routePayload.optJSONArray("route_segments") ?: JSONArray())
                if (!routePayload.isNull("duration_seconds")) {
                    payload.put("duration_seconds", routePayload.optLong("duration_seconds"))
                }
                if (!routePayload.isNull("started_at")) {
                    payload.put("route_started_at", routePayload.optString("started_at"))
                }
                journalCacheMutex.withMeasuredLock("write:${cacheMetricName(cacheFile)}") {
                    val writeStarted = PerformanceTrace.start()
                    withContext(Dispatchers.IO) {
                        val preserveLocalDraft = runCatching {
                            cacheFile.takeIf(File::exists)
                                ?.readText()
                                ?.let(::JSONObject)
                                ?.optBoolean(LOCAL_DRAFT_MARKER)
                        }.getOrNull() == true
                        if (preserveLocalDraft) payload.put(LOCAL_DRAFT_MARKER, true)
                        writeJsonAtomically(cacheFile, payload)
                    }.also {
                        PerformanceTrace.recordSince("cache_write ${cacheMetricName(cacheFile)}", writeStarted)
                    }
                }
                val hydrated = hydrateHikePayload(payload, hikeId, localMarks)
                if (hydrated.routeSegments.isNotEmpty()) trackingRepository.clearFinished(hikeId)
                recentlyLoadedHikes[hikeId] = SystemClock.elapsedRealtime()
                LoadResult(hydrated, fromCache = false)
            } catch (networkError: Exception) {
                val cached = readCachedText(cacheFile)
                val parseStarted = PerformanceTrace.start()
                val parsed = withContext(Dispatchers.Default) { cached?.let(::parseHike) }
                if (cached != null) PerformanceTrace.recordSince("cache_parse ${cacheMetricName(cacheFile)}", parseStarted)
                val overlay = fieldQueue.overlayHike(parsed, hikeId)
                if (overlay == null) throw networkError
                LoadResult(overlayRetainedTrackingRoute(overlay, hikeId), fromCache = true)
            }
        }
    }

    private suspend fun hydrateHikePayload(
        payload: JSONObject,
        hikeId: String,
        localMarks: List<FieldMark>,
    ): Hike {
        val parsed = withContext(Dispatchers.Default) { parseHike(payload.toString()) }
        val withMarks = overlayFieldMarks(parsed, localMarks)
        val overlay = fieldQueue.overlayHike(withMarks, hikeId)
            ?: throw IllegalStateException("Hike not found.")
        return overlayRetainedTrackingRoute(overlay, hikeId)
    }

    suspend fun loadCachedHike(hikeId: String, expectedPhotoCount: Int? = null): Hike? {
        val cacheFile = File(cacheDirectory, "hike-$hikeId.json")
        val cachedJson = readCachedText(cacheFile)
        val parseStarted = PerformanceTrace.start()
        val parsed = cachedJson?.let { json -> withContext(Dispatchers.Default) { parseHike(json) } }
        if (cachedJson != null) PerformanceTrace.recordSince("cache_parse ${cacheMetricName(cacheFile)}", parseStarted)
        val cached = fieldQueue.overlayHike(
            parsed?.let { overlayFieldMarks(it, fieldQueue.localFieldMarks(hikeId)) },
            hikeId,
        )?.let {
            overlayRetainedTrackingRoute(it, hikeId)
        }
        return if (expectedPhotoCount != null && cached?.photoCount != expectedPhotoCount) null else cached
    }

    private fun overlayFieldMarks(hike: Hike, local: List<FieldMark>): Hike {
        if (local.isEmpty()) return hike
        val merged = hike.fieldMarks.associateBy(FieldMark::id).toMutableMap()
        local.forEach { mark -> merged[mark.id] = mark }
        return hike.copy(fieldMarks = merged.values.sortedBy(FieldMark::markedAt))
    }

    private fun speciesIndexCacheFile(): File {
        val ownerKey = api.authAccount?.subject?.takeIf(String::isNotBlank) ?: "local"
        val accountHash = MessageDigest.getInstance("SHA-256")
            .digest(ownerKey.toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { byte -> "%02x".format(byte) }
        return File(cacheDirectory, "species-index-$accountHash.json")
    }

    suspend fun loadCachedSpecies(): LoadResult<List<SpeciesRecord>>? {
        val cacheFile = speciesIndexCacheFile()
        val legacyCacheFile = File(cacheDirectory, "species.json")
        val json = readCachedText(cacheFile)
            ?: (if (api.authAccount != null || !BuildConfig.GOOGLE_AUTH_ENABLED) {
                readCachedText(legacyCacheFile)
            } else {
                null
            })?.also { writeCachedText(cacheFile, it) }
            ?: return null
        val parseStarted = PerformanceTrace.start()
        val species = withContext(Dispatchers.Default) { parseSpeciesList(json) }
        PerformanceTrace.recordSince("cache_parse ${cacheMetricName(cacheFile)}", parseStarted)
        val deletedHikeIds = fieldQueue.deletedHikeIds()
        return LoadResult(
            value = species.mapNotNull { it.withoutHikes(deletedHikeIds) },
            fromCache = true,
        )
    }

    suspend fun loadSpecies(forceRefresh: Boolean = false): LoadResult<List<SpeciesRecord>> {
        val cacheKey = speciesIndexCacheFile().absolutePath
        if (!forceRefresh && wasLoadedRecently(recentlyLoadedSpeciesIndexes, cacheKey)) {
            loadCachedSpecies()?.let { return it.copy(fromCache = false) }
        }
        val result = loadWithCache(
            cacheFile = speciesIndexCacheFile(),
            fetch = {
                val startedAt = System.currentTimeMillis()
                api.getSpeciesJson().also { json ->
                    JSONArray(json).optJSONObject(0)?.let { row ->
                        foodUsePreferences.recordDatasetVersion(row.edibilityDatasetVersion(), startedAt)
                    }
                }
            },
            parse = ::parseSpeciesList,
        )
        if (!result.fromCache) {
            recentlyLoadedSpeciesIndexes[cacheKey] = SystemClock.elapsedRealtime()
        }
        val deletedHikeIds = fieldQueue.deletedHikeIds()
        return result.copy(
            value = result.value.mapNotNull { it.withoutHikes(deletedHikeIds) },
        )
    }

    suspend fun loadSpeciesDetail(
        key: String,
        forceRefresh: Boolean = false,
    ): LoadResult<SpeciesRecord> {
        val cacheFile = File(cacheDirectory, "species-${key.hashCode()}.json")
        val freshnessKey = "${speciesIndexCacheFile().absolutePath}:$key"
        if (!forceRefresh && wasLoadedRecently(recentlyLoadedSpeciesDetails, freshnessKey)) {
            val cachedJson = readCachedText(cacheFile)
            if (cachedJson != null) {
                val cached = withContext(Dispatchers.Default) { parseSpecies(cachedJson) }
                    .withoutHikes(fieldQueue.deletedHikeIds())
                    ?: throw IllegalStateException("This species record was removed with its hike.")
                return LoadResult(cached, fromCache = false)
            }
        }
        val result = loadWithCache(
            cacheFile = cacheFile,
            fetch = {
                val startedAt = System.currentTimeMillis()
                val json = api.getSpeciesDetailJson(key)
                withContext(Dispatchers.Default) {
                    val detail = JSONObject(json)
                    foodUsePreferences.recordDatasetVersion(detail.edibilityDatasetVersion(), startedAt)
                    val encounters = detail.optJSONArray("encounters")
                    for (index in 0 until (encounters?.length() ?: 0)) {
                        encounters?.optJSONObject(index)?.optJSONObject("photo")?.put(EdibilityReadStartedAt, startedAt)
                    }
                    detail.toString()
                }
            },
            parse = ::parseSpecies,
        )
        if (!result.fromCache) {
            recentlyLoadedSpeciesDetails[freshnessKey] = SystemClock.elapsedRealtime()
        }
        val filtered = result.value.withoutHikes(fieldQueue.deletedHikeIds())
            ?: throw IllegalStateException("This species record was removed with its hike.")
        return result.copy(value = filtered)
    }

    private fun wasLoadedRecently(
        cache: ConcurrentHashMap<String, Long>,
        key: String,
        maxAgeMs: Long = 60_000L,
    ): Boolean {
        val loadedAt = cache[key] ?: return false
        val age = SystemClock.elapsedRealtime() - loadedAt
        if (age < 0L || age > maxAgeMs) {
            cache.remove(key, loadedAt)
            return false
        }
        return true
    }

    suspend fun loadDiscoveryAreas(query: String = ""): LoadResult<List<DiscoveryArea>> = loadWithCache(
        cacheFile = File(cacheDirectory, "discovery-areas.json"),
        fetch = { api.getDiscoveryAreasJson(query) },
        parse = ::parseDiscoveryAreas,
    )

    suspend fun loadNearbySpecies(
        areaId: String?,
        targetDate: String,
        radiusKm: Int,
        iconicTaxa: List<String>,
        latitude: Double? = null,
        longitude: Double? = null,
        limit: Int = 50,
    ): LoadResult<NearbySpecies> {
        val cacheKey = listOf(
            areaId.orEmpty(),
            targetDate,
            radiusKm.toString(),
            iconicTaxa.joinToString(","),
            latitude?.let { "%.2f".format(java.util.Locale.US, it) }.orEmpty(),
            longitude?.let { "%.2f".format(java.util.Locale.US, it) }.orEmpty(),
            limit.toString(),
        ).joinToString("|").hashCode()
        val result = loadWithCache(
            cacheFile = File(cacheDirectory, "nearby-$cacheKey.json"),
            fetch = {
                api.getNearbySpeciesJson(
                    areaId = areaId,
                    targetDate = targetDate,
                    radiusKm = radiusKm,
                    iconicTaxa = iconicTaxa,
                    latitude = latitude,
                    longitude = longitude,
                    limit = limit,
                )
            },
            parse = ::parseNearbySpecies,
        )
        return result.copy(value = overlayPendingCredit(result.value))
    }

    suspend fun loadSpeciesQuests(): LoadResult<List<FieldQuest>> {
        val result = loadWithCache(
            cacheFile = File(cacheDirectory, "species-quests.json"),
            fetch = api::getSpeciesQuestsJson,
            parse = ::parseFieldQuests,
        )
        return result.copy(value = overlayPendingQuests(result.value))
    }

    suspend fun loadSpeciesQuest(questId: String): LoadResult<FieldQuest> {
        val result = loadWithCache(
            cacheFile = File(cacheDirectory, "species-quest-$questId.json"),
            fetch = { api.getSpeciesQuestJson(questId) },
            parse = ::parseFieldQuest,
        )
        return result.copy(value = overlayPendingQuests(listOf(result.value)).first())
    }

    suspend fun loadNearbySightings(
        nearby: NearbySpecies,
        taxonId: Long,
    ): LoadResult<QuestSightingsMap> {
        val cacheKey = listOf(
            nearby.areaId,
            nearby.latitude?.toString().orEmpty(),
            nearby.longitude?.toString().orEmpty(),
            nearby.targetDate,
            nearby.radiusKm.toString(),
            taxonId.toString(),
        ).joinToString("|").hashCode()
        return loadWithCache(
            cacheFile = File(cacheDirectory, "nearby-sightings-$cacheKey.json"),
            fetch = { api.getNearbySightingsJson(nearby, taxonId) },
            parse = ::parseQuestSightingsMap,
        )
    }

    suspend fun loadQuestSightings(questId: String, taxonId: Long): LoadResult<QuestSightingsMap> =
        loadWithCache(
            cacheFile = File(cacheDirectory, "quest-sightings-$questId-$taxonId.json"),
            fetch = { api.getQuestSightingsJson(questId, taxonId) },
            parse = ::parseQuestSightingsMap,
        )

    suspend fun createSpeciesQuest(
        areaId: String,
        targetDate: String,
        radiusKm: Int,
        iconicTaxon: String?,
        title: String,
        linkedHikeId: String?,
        focusTaxonIds: List<Long>,
        resultLimit: Int,
    ): FieldQuest {
        var questJson = api.createSpeciesQuest(
            areaId = areaId,
            targetDate = targetDate,
            radiusKm = radiusKm,
            iconicTaxon = iconicTaxon,
            title = title,
            linkedHikeId = linkedHikeId,
            resultLimit = resultLimit,
        )
        var quest = parseFieldQuest(questJson)
        if (focusTaxonIds.isNotEmpty()) {
            questJson = api.updateSpeciesQuest(quest.id, focusTaxonIds = focusTaxonIds.take(10))
            quest = parseFieldQuest(questJson)
        }
        withContext(Dispatchers.IO) {
            val listCache = File(cacheDirectory, "species-quests.json")
            val cachedItems = runCatching {
                listCache.takeIf { it.exists() }?.readText()?.let(::JSONArray)
            }.getOrNull() ?: JSONArray()
            val nextItems = JSONArray().put(JSONObject(questJson))
            for (index in 0 until cachedItems.length()) {
                val item = cachedItems.optJSONObject(index)
                if (item?.optString("id") != quest.id) nextItems.put(item)
            }
            listCache.writeText(nextItems.toString())
            File(cacheDirectory, "species-quest-${quest.id}.json").writeText(questJson)
        }
        return quest
    }

    suspend fun queueQuestFocus(quest: FieldQuest, focusTaxonIds: List<Long>): FieldQuest {
        fieldQueue.queueQuestFocus(quest.id, focusTaxonIds.take(10))
        return quest.withFocus(focusTaxonIds, pending = true)
    }

    suspend fun updateSpeciesQuest(
        questId: String,
        title: String? = null,
        status: String? = null,
        linkedHikeId: String? = null,
        setLinkedHike: Boolean = false,
    ): FieldQuest {
        val quest = parseFieldQuest(
            api.updateSpeciesQuest(
                questId = questId,
                title = title,
                status = status,
                linkedHikeId = linkedHikeId,
                setLinkedHike = setLinkedHike,
            ),
        )
        withContext(Dispatchers.IO) {
            File(cacheDirectory, "species-quests.json").delete()
            File(cacheDirectory, "species-quest-$questId.json").delete()
        }
        return quest
    }

    suspend fun deleteSpeciesQuest(questId: String) {
        api.deleteSpeciesQuest(questId)
        withContext(Dispatchers.IO) {
            File(cacheDirectory, "species-quests.json").delete()
            File(cacheDirectory, "species-quest-$questId.json").delete()
        }
    }

    suspend fun loadSightings(): LoadResult<List<Sighting>> {
        val result = loadWithCache(
            cacheFile = File(cacheDirectory, "sightings.json"),
            fetch = api::getSightingsJson,
            parse = ::parseSightings,
        )
        val deletedHikeIds = fieldQueue.deletedHikeIds()
        return result.copy(value = result.value.filterNot { it.hikeId in deletedHikeIds })
    }

    suspend fun loadMobileMapSummary(): LoadResult<MobileMapSummary> = loadWithCache(
        cacheFile = File(cacheDirectory, "map-summary.json"),
        fetch = api::getMobileMapSummaryJson,
        parse = ::parseMobileMapSummary,
    )

    suspend fun loadMobileMapViewport(
        west: Double,
        south: Double,
        east: Double,
        north: Double,
        zoom: Double,
    ): List<Sighting> {
        val sightings = withContext(Dispatchers.IO) {
            parseMobileMapViewport(api.getMobileMapViewportJson(west, south, east, north, zoom))
        }
        val deletedHikeIds = fieldQueue.deletedHikeIds()
        return sightings.filterNot { it.hikeId in deletedHikeIds }
    }

    /**
     * Reads the last complete map snapshot without waiting for the companion service.
     * The caller can render this immediately and revalidate both feeds in the background.
     */
    suspend fun loadCachedMapData(): CachedMapData {
        val (sightingsJson, routesJson) = journalCacheMutex.withMeasuredLock("read:map-snapshot") {
            val readStarted = PerformanceTrace.start()
            withContext(Dispatchers.IO) {
                File(cacheDirectory, "sightings.json").takeIf(File::exists)?.readText() to
                    File(cacheDirectory, "map-routes.json").takeIf(File::exists)?.readText()
            }.also {
                PerformanceTrace.recordSince("cache_read map-snapshot", readStarted)
            }
        }
        val deletedHikeIds = fieldQueue.deletedHikeIds()
        val sightings = sightingsJson
            ?.takeIf(String::isNotBlank)
            ?.let { json -> withContext(Dispatchers.Default) { parseSightings(json) } }
            .orEmpty()
            .filterNot { it.hikeId in deletedHikeIds }
        val cachedRoutes = routesJson
            ?.takeIf(String::isNotBlank)
            ?.let { json -> withContext(Dispatchers.Default) { parseMapRoutes(json) } }
            .orEmpty()
        return CachedMapData(
            sightings = sightings,
            routeSegments = overlayLocalMapRoutes(cachedRoutes, deletedHikeIds),
            available = !sightingsJson.isNullOrBlank() || !routesJson.isNullOrBlank(),
        )
    }

    suspend fun loadMapRouteSegments(): LoadResult<List<List<RoutePoint>>> {
        val pendingRoutes = fieldQueue.pendingRoutesByHikeId()
        val retainedRoutes = trackingRepository.allFinishedRoutesByHikeId()
            .mapValues { (_, segments) ->
                segments.map { segment ->
                    segment.map { point -> RoutePoint(point.latitude, point.longitude) }
                }.filter { it.size >= 2 }
            }
            .filterValues { it.isNotEmpty() }
        val deletedHikeIds = fieldQueue.deletedHikeIds()
        val result = try {
            loadWithCache(
                cacheFile = File(cacheDirectory, "map-routes.json"),
                fetch = api::getMapRoutesJson,
                parse = ::parseMapRoutes,
            )
        } catch (networkError: Exception) {
            val localRoutes = (retainedRoutes + pendingRoutes)
                .filterKeys { it !in deletedHikeIds }
                .values
                .flatten()
            if (localRoutes.isEmpty()) throw networkError
            return LoadResult(localRoutes, fromCache = true)
        }

        return LoadResult(
            value = overlayLocalMapRoutes(
                serverRoutes = result.value,
                deletedHikeIds = deletedHikeIds,
                retainedRoutes = retainedRoutes,
                pendingRoutes = pendingRoutes,
            ),
            fromCache = result.fromCache,
        )
    }

    private suspend fun overlayLocalMapRoutes(
        serverRoutes: List<MapRoute>,
        deletedHikeIds: Set<String>,
        retainedRoutes: Map<String, List<List<RoutePoint>>>? = null,
        pendingRoutes: Map<String, List<List<RoutePoint>>>? = null,
    ): List<List<RoutePoint>> {
        val localRetainedRoutes = retainedRoutes ?: trackingRepository.allFinishedRoutesByHikeId()
            .mapValues { (_, segments) ->
                segments.map { segment ->
                    segment.map { point -> RoutePoint(point.latitude, point.longitude) }
                }.filter { it.size >= 2 }
            }
            .filterValues { it.isNotEmpty() }
        val localPendingRoutes = pendingRoutes ?: fieldQueue.pendingRoutesByHikeId()
        val mergedRoutes = serverRoutes.associate { it.hikeId to it.segments }.toMutableMap()
        localRetainedRoutes.forEach { (hikeId, segments) ->
            if (mergedRoutes[hikeId].isNullOrEmpty()) mergedRoutes[hikeId] = segments
        }
        localPendingRoutes.forEach { (hikeId, segments) -> mergedRoutes[hikeId] = segments }
        deletedHikeIds.forEach(mergedRoutes::remove)
        return mergedRoutes.values.flatten()
    }

    suspend fun loadReviewQueue(): LoadResult<List<ReviewItem>> {
        val result = loadWithCache(
            cacheFile = File(cacheDirectory, "species-review.json"),
            fetch = api::getReviewQueueJson,
            parse = ::parseReviewQueue,
        )
        val pendingDecisions = fieldQueue.pendingReviewPhotoIds()
        val pendingUploads = fieldQueue.pendingReviewUploads()
        val deletedHikeIds = fieldQueue.deletedHikeIds()
        val hikesById = if (pendingUploads.isEmpty()) {
            emptyMap()
        } else {
            runCatching { loadCachedHikes().orEmpty().associateBy(Hike::id) }.getOrDefault(emptyMap())
        }
        val serverItems = result.value.filterNot {
            it.id in pendingDecisions || it.hikeId in deletedHikeIds
        }
        val localItems = pendingUploads
            .filterNot { it.hikeId in deletedHikeIds }
            .map { photo ->
                val hike = photo.hikeId?.let(hikesById::get)
                ReviewItem(
                    id = photo.id,
                    photo = photo,
                    hikeId = photo.hikeId,
                    hikeTitle = hike?.title ?: "Outing awaiting sync",
                    hikeDate = hike?.hikeDate.orEmpty(),
                    locationName = hike?.locationName.orEmpty(),
                    state = "waiting",
                    observationId = null,
                    candidates = emptyList(),
                )
            }
        return result.copy(
            value = mergeReviewQueueItems(serverItems, localItems),
        )
    }

    suspend fun requestReviewRecommendation(photoId: String): ReviewItem {
        val item = parseReviewItem(api.requestReviewRecommendation(photoId))
        withContext(Dispatchers.IO) {
            File(cacheDirectory, "species-review.json").delete()
        }
        return item
    }

    suspend fun requestReviewBatch(groups: List<List<String>>): ReviewBatchResult {
        val result = parseReviewBatchResult(api.requestReviewBatch(groups))
        withContext(Dispatchers.IO) {
            File(cacheDirectory, "species-review.json").delete()
        }
        return result
    }

    suspend fun startReviewBatch(groups: List<List<String>>, clientRequestId: String? = null): ReviewBatchStatus =
        parseReviewBatchStatus(api.startReviewBatch(groups, clientRequestId))

    suspend fun getReviewBatchStatus(jobId: String): ReviewBatchStatus =
        parseReviewBatchStatus(api.getReviewBatchStatus(jobId))

    suspend fun getInatAuthorizationUrl(): String = api.getInatAuthorizationUrl()

    suspend fun loadPublishQueue(): LoadResult<PublishQueue> {
        val result = loadWithCache(
            cacheFile = File(cacheDirectory, "species-publish.json"),
            fetch = api::getPublishQueueJson,
            parse = ::parsePublishQueue,
        )
        val deletedHikeIds = fieldQueue.deletedHikeIds()
        val items = result.value.items.filterNot { it.hikeId in deletedHikeIds }
        return result.copy(
            value = result.value.copy(
                readyCount = items.count { it.state == "ready" },
                needsAttentionCount = items.count { it.state == "needs_attention" },
                postedCount = items.count { it.state == "posted" },
                items = items,
            ),
        )
    }

    suspend fun publishObservation(item: PublishItem, options: PublishOptions): PublishItem {
        val published = parsePublishItem(api.publishObservation(item.id, options))
        invalidateSpeciesCaches()
        return published
    }

    suspend fun startPublishBatch(
        groups: List<List<String>>,
        options: PublishOptions,
        clientRequestId: String? = null,
    ): PublishBatchStatus = parsePublishBatchStatus(api.startPublishBatch(groups, options, clientRequestId))

    suspend fun getPublishBatchStatus(jobId: String): PublishBatchStatus =
        parsePublishBatchStatus(api.getPublishBatchStatus(jobId))

    suspend fun decideReview(
        item: ReviewItem,
        action: String,
        candidate: ReviewCandidate?,
    ) {
        fieldQueue.queueReview(item, action, candidate)
        invalidateSpeciesCaches()
    }

    suspend fun createHike(draft: HikeDraft): Hike {
        val hike = fieldQueue.queueCreateHike(draft)
        cacheLocalDraft(hike)
        return hike
    }

    suspend fun createRecordedHike(
        hikeId: String,
        draft: HikeDraft,
        route: RecordedRouteUpload?,
    ): Hike {
        val hike = fieldQueue.queueCreateHike(draft, hikeId)
        route?.let { fieldQueue.queueRecordedRoute(hikeId, it) }
        val recorded = hike.copy(
            durationSeconds = route?.durationSeconds,
            routeStartedAt = route?.startedAt,
            routeSegments = route?.routeSegments.orEmpty(),
        )
        cacheLocalDraft(recorded)
        return recorded
    }

    private suspend fun overlayRetainedTrackingRoute(hike: Hike, hikeId: String): Hike {
        val recording = trackingRepository.finished(hikeId) ?: return hike
        val routeSegments = recording.routeSegments
            .map { segment ->
                segment.map { point -> RoutePoint(point.latitude, point.longitude) }
            }
            .filter { it.size >= 2 }
        return hike.copy(
            distanceMiles = hike.distanceMiles
                ?: (recording.distanceMeters / METERS_PER_MILE).coerceAtLeast(0.0),
            durationSeconds = hike.durationSeconds
                ?: ((recording.activeElapsedMs + 500L) / 1_000L).coerceAtLeast(0L),
            routeStartedAt = hike.routeStartedAt
                ?: Instant.ofEpochMilli(recording.startedAtEpochMs).toString(),
            routeSegments = hike.routeSegments.ifEmpty { routeSegments },
        )
    }

    private suspend fun cacheLocalDraft(hike: Hike) = journalCacheMutex.withMeasuredLock("write:hike_detail") {
        withContext(Dispatchers.IO) {
            writeJsonAtomically(
                File(cacheDirectory, "hike-${hike.id}.json"),
                hike.toLocalDraftJson(),
            )
        }
    }

    private suspend fun updateCachedDraft(hikeId: String, draft: HikeDraft) = journalCacheMutex.withMeasuredLock("write:hike_detail") {
        withContext(Dispatchers.IO) {
            val cacheFile = File(cacheDirectory, "hike-$hikeId.json")
            if (!cacheFile.exists()) return@withContext
            val payload = runCatching { JSONObject(cacheFile.readText()) }.getOrNull()
                ?: return@withContext
            payload
                .put("title", draft.title)
                .put("hike_date", draft.hikeDate)
                .put("distance_miles", draft.distanceMiles ?: JSONObject.NULL)
                .put("location_name", draft.locationName)
                .put("notes", draft.notes)
            writeJsonAtomically(cacheFile, payload)
        }
    }

    private suspend fun loadCachedHikeFiles(): List<CachedHikeFile> {
        val cachedFiles = journalCacheMutex.withMeasuredLock("read:hike-cache-files") {
            val readStarted = PerformanceTrace.start()
            withContext(Dispatchers.IO) {
                cacheDirectory.listFiles()
                    .orEmpty()
                    .asSequence()
                    .filter { it.isFile && it.name.startsWith("hike-") && it.extension == "json" }
                    .mapNotNull { file -> runCatching { file to file.readText() }.getOrNull() }
                    .toList()
            }.also {
                PerformanceTrace.recordSince("cache_read hike-cache-files", readStarted, "files=${it.size}")
            }
        }
        val parseStarted = PerformanceTrace.start()
        val parsed = withContext(Dispatchers.Default) {
            cachedFiles.mapNotNull { (_, json) ->
                runCatching {
                    val payload = JSONObject(json)
                    val hike = parseHike(payload.toString()).takeIf { it.id.isNotBlank() }
                        ?: return@runCatching null
                    CachedHikeFile(hike = hike, isLocalDraft = payload.optBoolean(LOCAL_DRAFT_MARKER))
                }.getOrNull()
            }
        }
        PerformanceTrace.recordSince("cache_parse hike-cache-files", parseStarted, "files=${cachedFiles.size}")
        return parsed
    }

    private suspend fun clearVerifiedLocalDraftMarkers(verifiedHikeIds: Set<String>) =
        journalCacheMutex.withMeasuredLock("write:verified-hike-cache") {
            withContext(Dispatchers.IO) {
                verifiedHikeIds.forEach { hikeId ->
                    val cacheFile = File(cacheDirectory, "hike-$hikeId.json")
                    runCatching {
                        if (!cacheFile.exists()) return@runCatching
                        val payload = JSONObject(cacheFile.readText())
                        if (!payload.optBoolean(LOCAL_DRAFT_MARKER)) return@runCatching
                        payload.remove(LOCAL_DRAFT_MARKER)
                        writeJsonAtomically(cacheFile, payload)
                    }
                }
            }
        }

    suspend fun updateHike(hikeId: String, draft: HikeDraft) {
        fieldQueue.queueUpdateHike(hikeId, draft)
        updateCachedDraft(hikeId, draft)
    }

    suspend fun setArchived(hikeId: String, archived: Boolean) {
        fieldQueue.queueArchive(hikeId, archived)
    }

    suspend fun deleteHike(
        hikeId: String,
        remoteDeletionAllowed: Boolean,
    ): HikeDeletionResult {
        val result = FieldSyncEngine(appContext).deleteHike(
            hikeId = hikeId,
            remoteDeletionAllowed = remoteDeletionAllowed,
        )
        return when {
            result.needsAttention -> HikeDeletionResult(
                warning = "Deletion needs sync attention: ${result.lastError ?: "check the companion service"}.",
            )
            result.cleanupFailures > 0 -> HikeDeletionResult(
                notice = "Hike deleted. Android will finish removing ${result.cleanupFailures} temporary local " +
                    "file${if (result.cleanupFailures == 1) "" else "s"} during sync.",
            )
            result.pending -> HikeDeletionResult(
                notice = "Deletion queued. It will finish automatically when the companion service is reachable.",
            )
            else -> HikeDeletionResult(notice = "Hike deleted.")
        }
    }

    suspend fun setHikeCover(hikeId: String, photoId: String?, coverUrl: String) {
        fieldQueue.queueHikeCover(hikeId, photoId, coverUrl)
        cacheHikeCover(appContext, hikeId, photoId, coverUrl)
    }

    suspend fun uploadPhoto(
        hikeId: String,
        uri: Uri,
        caption: String,
        queueForReview: Boolean,
        scheduleSync: Boolean = true,
    ): Photo = fieldQueue.queuePhoto(hikeId, uri, caption, queueForReview, scheduleSync)

    fun scheduleSync() = SyncScheduler.schedule(appContext)

    suspend fun uploadRoute(hikeId: String, uri: Uri) {
        fieldQueue.queueRoute(hikeId, uri)
    }

    suspend fun inspectMediaLocations(uris: List<Uri>): MediaLocationSummary =
        fieldQueue.inspectMediaLocations(uris)

    suspend fun updateCaption(photoId: String, hikeId: String?, caption: String) =
        fieldQueue.queueCaption(photoId, hikeId, caption)

    suspend fun deletePhoto(photoId: String, hikeId: String?) {
        fieldQueue.queueDeletePhoto(photoId, hikeId)
        invalidateSpeciesCaches()
    }

    suspend fun setSpeciesReview(
        photoId: String,
        hikeId: String?,
        queued: Boolean,
        scheduleSync: Boolean = true,
    ) {
        fieldQueue.queueSpeciesReview(photoId, hikeId, queued, scheduleSync)
        withContext(Dispatchers.IO) { File(cacheDirectory, "species-review.json").delete() }
    }

    suspend fun setSpeciesReviewBatch(
        selections: List<SpeciesReviewSelection>,
        queued: Boolean = true,
    ) {
        fieldQueue.queueSpeciesReviewBatch(selections, queued = queued)
        withContext(Dispatchers.IO) { File(cacheDirectory, "species-review.json").delete() }
    }

    suspend fun assignKnownSpecies(photoId: String, hikeId: String?, species: SpeciesRecord) {
        fieldQueue.queueKnownSpecies(photoId, hikeId, species)
        invalidateSpeciesCaches()
    }

    suspend fun assignCustomSpecies(
        photoId: String,
        hikeId: String?,
        commonName: String,
        scientificName: String,
    ) {
        fieldQueue.queueCustomSpecies(photoId, hikeId, commonName, scientificName)
        invalidateSpeciesCaches()
    }

    suspend fun removeSpecies(photoId: String, hikeId: String?) {
        fieldQueue.queueRemoveSpecies(photoId, hikeId)
        invalidateSpeciesCaches()
    }

    private suspend fun invalidateSpeciesCaches() = withContext(Dispatchers.IO) {
        recentlyLoadedSpeciesIndexes.clear()
        recentlyLoadedSpeciesDetails.clear()
        File(cacheDirectory, "species-review.json").delete()
        File(cacheDirectory, "species-publish.json").delete()
        File(cacheDirectory, "sightings.json").delete()
        File(cacheDirectory, "species.json").delete()
        cacheDirectory.listFiles().orEmpty()
            .filter { it.name.startsWith("species-index-") && it.extension == "json" }
            .forEach(File::delete)
    }

    suspend fun syncNow(): Boolean {
        val drained = FieldSyncEngine(appContext).drain()
        syncFieldChecklists()
        syncInatUpdateDecisions()
        return drained
    }

    suspend fun syncPhotoNow(photoId: String): Boolean = FieldSyncEngine(appContext).drain(photoId)

    suspend fun retryAttention() = fieldQueue.retryAttention()

    suspend fun retryAuthenticationAttention() = fieldQueue.retryAuthenticationAttention()

    suspend fun discardSyncAttention() = fieldQueue.discardAttention()

    private suspend fun overlayPendingCredit(nearby: NearbySpecies): NearbySpecies {
        val pendingTaxonIds = fieldQueue.pendingCreditTaxonIds()
        if (pendingTaxonIds.isEmpty()) return nearby
        return nearby.copy(
            taxa = nearby.taxa.map { taxon ->
                if (!taxon.collected && taxon.taxonId in pendingTaxonIds) {
                    taxon.copy(pendingCredit = true)
                } else {
                    taxon
                }
            },
        )
    }

    private suspend fun overlayPendingQuests(quests: List<FieldQuest>): List<FieldQuest> {
        val pendingFocus = fieldQueue.pendingQuestFocus()
        val pendingCredits = fieldQueue.pendingCreditTaxonIds()
        val deletedHikeIds = fieldQueue.deletedHikeIds()
        return quests.map { quest ->
            val focus = pendingFocus[quest.id]
            val unlinked = if (quest.linkedHikeId in deletedHikeIds) {
                quest.copy(linkedHikeId = null)
            } else {
                quest
            }
            val focused = if (focus == null) unlinked else unlinked.withFocus(focus, pending = true)
            focused.copy(
                taxa = focused.taxa.map { taxon ->
                    if (!taxon.collected && taxon.taxonId in pendingCredits) {
                        taxon.copy(pendingCredit = true)
                    } else {
                        taxon
                    }
                },
            )
        }
    }

    private suspend fun readCachedText(cacheFile: File): String? =
        journalCacheMutex.withMeasuredLock("read:${cacheMetricName(cacheFile)}") {
            val readStarted = PerformanceTrace.start()
            withContext(Dispatchers.IO) {
                cacheFile.takeIf(File::exists)?.readText()?.takeIf(String::isNotBlank)
            }.also {
                PerformanceTrace.recordSince("cache_read ${cacheMetricName(cacheFile)}", readStarted)
            }
        }

    private suspend fun writeCachedText(cacheFile: File, json: String) =
        journalCacheMutex.withMeasuredLock("write:${cacheMetricName(cacheFile)}") {
            val writeStarted = PerformanceTrace.start()
            withContext(Dispatchers.IO) { writeJsonAtomically(cacheFile, json) }.also {
                PerformanceTrace.recordSince("cache_write ${cacheMetricName(cacheFile)}", writeStarted)
            }
        }

    private suspend fun <T> withCacheLoadLock(cacheFile: File, block: suspend () -> T): T {
        val resourceLock = cacheLoadLocks.computeIfAbsent(cacheFile.absolutePath) { Mutex() }
        return resourceLock.withMeasuredLock("resource:${cacheMetricName(cacheFile)}", block)
    }

    private suspend fun <T> loadWithCache(
        cacheFile: File,
        fetch: suspend () -> String,
        parse: (String) -> T,
    ): LoadResult<T> = withCacheLoadLock(cacheFile) {
        try {
            val json = fetch()
            writeCachedText(cacheFile, json)
            val parseStarted = PerformanceTrace.start()
            val value = withContext(Dispatchers.Default) { parse(json) }
            PerformanceTrace.recordSince("cache_parse ${cacheMetricName(cacheFile)}", parseStarted)
            LoadResult(value, fromCache = false)
        } catch (networkError: Exception) {
            val cached = readCachedText(cacheFile)
            if (cached.isNullOrBlank()) throw networkError
            if (!canUseCachedLoad(networkError)) throw networkError
            val parseStarted = PerformanceTrace.start()
            val value = withContext(Dispatchers.Default) { parse(cached) }
            PerformanceTrace.recordSince("cache_parse ${cacheMetricName(cacheFile)}", parseStarted)
            LoadResult(value, fromCache = true)
        }
    }
}

internal fun canUseCachedLoad(error: Throwable): Boolean = when (error) {
    is ApiException -> error.statusCode in setOf(408, 425, 429) || error.statusCode >= 500
    is IOException -> true
    else -> false
}

internal fun mergeReviewQueueItems(
    serverItems: List<ReviewItem>,
    pendingLocalItems: List<ReviewItem>,
): List<ReviewItem> {
    val serverIds = serverItems.mapTo(mutableSetOf(), ReviewItem::id)
    return serverItems + pendingLocalItems.filterNot { it.id in serverIds }
}

private const val METERS_PER_MILE = 1_609.344
private const val LOCAL_DRAFT_MARKER = "local_android_draft"

private data class CachedHikeFile(
    val hike: Hike,
    val isLocalDraft: Boolean,
)

internal fun mergeCachedHikeDetail(archive: Hike?, detail: Hike): Hike {
    if (archive == null || detail.coverUrl.isNotBlank() || archive.coverUrl.isBlank()) return detail
    return detail.copy(
        coverUrl = archive.coverUrl,
        coverPhotoId = archive.coverPhotoId,
    )
}

internal fun restoreMatchingCachedCover(archive: Hike, detail: Hike): Hike {
    if (
        archive.coverUrl.isNotBlank() ||
        detail.coverUrl.isBlank() ||
        archive.coverPhotoId != detail.coverPhotoId
    ) {
        return archive
    }
    return archive.copy(coverUrl = detail.coverUrl)
}

internal suspend fun cacheHikeCover(
    context: Context,
    hikeId: String,
    photoId: String?,
    coverUrl: String,
) = journalCacheMutex.withMeasuredLock("write:hike_detail_cover") {
    withContext(Dispatchers.IO) {
        val cacheDirectory = File(context.filesDir, "journal-cache")
        val detailCache = File(cacheDirectory, "hike-$hikeId.json")
        runCatching {
            if (detailCache.exists()) {
                val payload = JSONObject(detailCache.readText())
                    .put("cover_photo_id", photoId ?: JSONObject.NULL)
                    .put("cover_url", coverUrl)
                writeJsonAtomically(detailCache, payload)
            }
        }
        val archiveCache = File(cacheDirectory, "hikes.json")
        runCatching {
            if (archiveCache.exists()) {
                val payload = JSONArray(archiveCache.readText())
                for (index in 0 until payload.length()) {
                    payload.optJSONObject(index)
                        ?.takeIf { it.optString("id") == hikeId }
                        ?.put("cover_photo_id", photoId ?: JSONObject.NULL)
                        ?.put("cover_url", coverUrl)
                }
                writeJsonAtomically(archiveCache, payload)
            }
        }
    }
}

private fun genericPlaceProfile(location: HikeLocation): PlaceProfile = PlaceProfile(
    locationId = location.id,
    name = location.name,
    latitude = location.latitude,
    longitude = location.longitude,
    firstVisit = null,
    latestVisit = null,
    outingCount = 0,
    totalDistanceMiles = 0.0,
    totalDurationSeconds = 0,
    observationCount = 0,
    speciesCount = 0,
    taxonCounts = emptyList(),
    taxonGroups = emptyList(),
    seasonalHistory = SeasonalHistory(
        months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
            .mapIndexed { index, label -> SeasonalMonth(index + 1, label, 0, 0.0) },
        guidance = "No personal observations have been recorded here yet.",
    ),
    visits = emptyList(),
    guidance = "Live planning conditions are available before your first recorded visit.",
)

private fun PlaceProfile.withFallbackCoordinates(location: HikeLocation?): PlaceProfile = copy(
    latitude = latitude ?: location?.latitude,
    longitude = longitude ?: location?.longitude,
)

private fun Hike.toLocalDraftJson(): JSONObject = JSONObject()
    .put("id", id)
    .put("title", title)
    .put("hike_date", hikeDate)
    .put("distance_miles", distanceMiles ?: JSONObject.NULL)
    .put("duration_seconds", durationSeconds ?: JSONObject.NULL)
    .put("route_started_at", routeStartedAt ?: JSONObject.NULL)
    .put("location_name", locationName)
    .put("notes", notes)
    .put("is_archived", isArchived)
    .put("is_standalone", isStandalone)
    .put("cover_url", coverUrl)
    .put("cover_photo_id", coverPhotoId ?: JSONObject.NULL)
    .put("photo_count", photoCount)
    .put("species_count", speciesCount)
    // Pending operations are overlaid from Room. The durable cache represents the last locally
    // complete hike once those operations have been acknowledged and removed.
    .put("sync_state", "synced")
    .put("photos", JSONArray())
    .put(
        "route_segments",
        JSONArray().apply {
            routeSegments.filter { it.size >= 2 }.forEach { segment ->
                put(JSONArray().apply {
                    segment.forEach { point ->
                        put(JSONObject().put("lat", point.latitude).put("lng", point.longitude))
                    }
                })
            }
        },
    )
    .put(LOCAL_DRAFT_MARKER, true)

private fun writeJsonAtomically(destination: File, payload: JSONObject) =
    writeJsonAtomically(destination, payload.toString())

private fun writeJsonAtomically(destination: File, payload: JSONArray) =
    writeJsonAtomically(destination, payload.toString())

private fun writeJsonAtomically(destination: File, payload: String) {
    destination.parentFile?.mkdirs()
    val temporary = File(destination.parentFile, ".${destination.name}.${System.nanoTime()}.tmp")
    try {
        temporary.writeText(payload)
        try {
            java.nio.file.Files.move(
                temporary.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(
                temporary.toPath(),
                destination.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    } finally {
        if (temporary.exists()) temporary.delete()
    }
}

private fun FieldQuest.withFocus(focusTaxonIds: List<Long>, pending: Boolean): FieldQuest {
    val order = focusTaxonIds.take(10).withIndex().associate { (index, taxonId) -> taxonId to index + 1 }
    return copy(
        taxa = taxa.map { it.copy(focusOrder = order[it.taxonId]) },
        pendingFocusSync = pending,
    )
}

internal fun SpeciesRecord.withoutHikes(deletedHikeIds: Set<String>): SpeciesRecord? {
    if (deletedHikeIds.isEmpty() || hikeIds.none { it in deletedHikeIds }) return this
    val removedEncounterCount = deletedHikeIds.sumOf { hikeEncounterCounts[it] ?: 0 }
    val remainingEncounterCount = (encounterCount - removedEncounterCount).coerceAtLeast(0)
    val remainingHikeCounts = hikeEncounterCounts.filterKeys { it !in deletedHikeIds }
    val removedCoverUrls = hikeCoverUrls.filterKeys { it in deletedHikeIds }.values.toSet()
    val remainingCoverUrls = hikeCoverUrls.filterKeys { it !in deletedHikeIds }
    val remainingLatestSeen = hikeLatestSeen.filterKeys { it !in deletedHikeIds }
    val remainingEncounters = encounters.filterNot { it.hikeId in deletedHikeIds }
    if (remainingEncounterCount == 0 && remainingEncounters.isEmpty()) return null
    val nextCoverUrl = if (coverUrl in removedCoverUrls) {
        remainingCoverUrls.values.firstOrNull()
            ?: remainingEncounters.firstOrNull()?.photo?.url.orEmpty()
    } else {
        coverUrl
    }
    val removedLatestSeen = hikeLatestSeen.filterKeys { it in deletedHikeIds }.values.toSet()
    val nextLatestSeen = if (latestSeen in removedLatestSeen) {
        latestObservedValue(remainingLatestSeen.values + remainingEncounters.mapNotNull { it.observedOn })
    } else {
        latestSeen
    }
    return copy(
        encounterCount = remainingEncounterCount,
        hikeCount = remainingHikeCounts.size,
        hikeIds = hikeIds.filterNot { it in deletedHikeIds },
        hikeEncounterCounts = remainingHikeCounts,
        hikeCoverUrls = remainingCoverUrls,
        hikeLatestSeen = remainingLatestSeen,
        latestSeen = nextLatestSeen,
        coverUrl = nextCoverUrl,
        encounters = remainingEncounters,
    )
}
