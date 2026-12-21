package com.afarmessage.app.data

import android.content.Context
import com.afarmessage.app.service.AppLogger
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class StateEntry(
    val key: String,
    val payloadJson: String,
    val createdAt: Long,
    val updatedAt: Long,
    val expiresAt: Long // 0 = never expires
)

data class DimensionRecord(
    val dimension: String,
    val value: String,
    val rawText: String,
    val rawTitle: String,
    val receivedAt: Long
)

data class CorrelationBucket(
    val groupKey: String,
    val windowStartAt: Long,
    val records: LinkedHashMap<String, DimensionRecord> = linkedMapOf(),
    var emittedCount: Int = 0,
    val emittedDimensions: MutableSet<String> = mutableSetOf()
)

data class ChannelHealthState(
    var inFailover: Boolean = false,
    var lastError: String = "",
    var failedAt: Long = 0L,
    var consecutiveProbeSuccess: Int = 0,
    var lastProbedAt: Long = 0L,
    var probeIntervalSeconds: Int = 60,
    var probeMode: String = "LIGHT_PING",
    var recoverSuccessThreshold: Int = 1,
    var notifyOnRecover: Boolean = true
)

/**
 * Unified persistent state store backing AGGREGATE_CORRELATE buckets,
 * Rhino JS KV API, and ChannelFailoverRouter health state.
 * - Microsecond ConcurrentHashMap reads/writes
 * - 300ms debounced atomic JSON persistence to filesDir/state_store.json
 * - 500-entry hard LRU cap + automatic TTL expiry cleanup
 * - Per-key Mutex for race-free concurrent multi-source aggregation
 * - Isolated "test:" namespace for dry-run / batch regression testing
 */
object StateStore {
    private const val FILE_NAME = "state_store.json"
    private const val MAX_ENTRIES = 500
    private const val FAILOVER_PREFIX = "failover:"

    private val gson: Gson = GsonBuilder().create()
    private val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val entries = ConcurrentHashMap<String, StateEntry>()
    private val keyLocks = ConcurrentHashMap<String, Mutex>()
    private val persistLock = Any()

    @Volatile private var persistJob: Job? = null
    @Volatile private var stateFile: File? = null

    @Synchronized
    fun init(context: Context) {
        val f = File(context.applicationContext.filesDir, FILE_NAME)
        stateFile = f
        if (!f.exists()) return
        runCatching {
            val type = object : TypeToken<List<StateEntry>>() {}.type
            val loaded: List<StateEntry>? = gson.fromJson(f.readText(Charsets.UTF_8), type)
            val now = System.currentTimeMillis()
            entries.clear()
            loaded?.forEach { entry ->
                if (entry.key.isNotBlank() && (entry.expiresAt == 0L || entry.expiresAt > now)) {
                    // Never restore stale test: entries across app restarts
                    if (!entry.key.startsWith("test:")) {
                        entries[entry.key] = entry
                    }
                }
            }
        }.onFailure {
            AppLogger.warn("StateStore", "E8002", "Failed to load state_store.json: ${it.message}")
        }
    }

    suspend fun <T> withKeyLock(lockKey: String, block: suspend () -> T): T {
        val mutex = keyLocks.computeIfAbsent(lockKey) { Mutex() }
        return mutex.withLock { block() }
    }

    fun getEntry(key: String, now: Long = System.currentTimeMillis()): StateEntry? {
        val e = entries[key] ?: return null
        if (e.expiresAt > 0L && now >= e.expiresAt) {
            entries.remove(key)
            schedulePersist()
            return null
        }
        return e
    }

    fun putEntry(key: String, payloadJson: String, ttlSeconds: Int = 0, now: Long = System.currentTimeMillis()) {
        val existing = entries[key]
        val expiresAt = if (ttlSeconds > 0) now + ttlSeconds * 1000L else 0L
        entries[key] = StateEntry(
            key = key,
            payloadJson = payloadJson,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
            expiresAt = expiresAt
        )
        evictIfNeeded(now)
        if (!key.startsWith("test:")) {
            schedulePersist()
        }
    }

    fun deleteEntry(key: String): Boolean {
        val removed = entries.remove(key) != null
        if (removed && !key.startsWith("test:")) schedulePersist()
        return removed
    }

    fun clearNamespace(prefix: String): Int {
        val keys = entries.keys.filter { it.startsWith(prefix) }
        keys.forEach { entries.remove(it) }
        if (keys.isNotEmpty() && !prefix.startsWith("test:")) schedulePersist()
        return keys.size
    }

    fun clearTestNamespace(): Int = clearNamespace("test:")

    // ---- CorrelationBucket helpers ----

    fun getBucket(bucketKey: String, windowSeconds: Int, now: Long = System.currentTimeMillis()): CorrelationBucket? {
        val entry = getEntry(bucketKey, now) ?: return null
        val bucket = runCatching { gson.fromJson(entry.payloadJson, CorrelationBucket::class.java) }.getOrNull() ?: return null
        if (windowSeconds > 0 && now - bucket.windowStartAt >= windowSeconds * 1000L) {
            entries.remove(bucketKey)
            if (!bucketKey.startsWith("test:")) schedulePersist()
            return null
        }
        return bucket
    }

    fun saveBucket(bucketKey: String, bucket: CorrelationBucket, windowSeconds: Int, now: Long = System.currentTimeMillis()) {
        val remainingSec = if (windowSeconds > 0) {
            val elapsedMs = (now - bucket.windowStartAt).coerceAtLeast(0L)
            val remMs = (windowSeconds * 1000L - elapsedMs).coerceAtLeast(1000L)
            ((remMs + 999L) / 1000L).toInt()
        } else 0
        putEntry(bucketKey, gson.toJson(bucket), remainingSec, now)
    }

    // ---- Rhino JS KV helpers ----

    fun kvGet(key: String, namespace: String = "js:"): String {
        return getEntry("$namespace$key")?.payloadJson.orEmpty()
    }

    fun kvSet(key: String, value: String, ttlSeconds: Int = 0, namespace: String = "js:") {
        putEntry("$namespace$key", value, ttlSeconds)
    }

    fun kvDelete(key: String, namespace: String = "js:"): Boolean {
        return deleteEntry("$namespace$key")
    }

    // ---- Failover health state helpers ----

    fun getFailoverState(channelId: String): ChannelHealthState? {
        val entry = getEntry("$FAILOVER_PREFIX$channelId") ?: return null
        return runCatching { gson.fromJson(entry.payloadJson, ChannelHealthState::class.java) }.getOrNull()
    }

    fun saveFailoverState(channelId: String, state: ChannelHealthState) {
        putEntry("$FAILOVER_PREFIX$channelId", gson.toJson(state), ttlSeconds = 0)
    }

    fun getAllFailoverStates(): Map<String, ChannelHealthState> {
        val out = linkedMapOf<String, ChannelHealthState>()
        entries.entries.forEach { (k, v) ->
            if (k.startsWith(FAILOVER_PREFIX)) {
                val cid = k.removePrefix(FAILOVER_PREFIX)
                runCatching { gson.fromJson(v.payloadJson, ChannelHealthState::class.java) }
                    .getOrNull()?.let { out[cid] = it }
            }
        }
        return out
    }

    fun stats(): Map<String, Any> {
        val now = System.currentTimeMillis()
        val prodCount = entries.keys.count { !it.startsWith("test:") }
        val testCount = entries.keys.count { it.startsWith("test:") }
        return mapOf(
            "prodEntries" to prodCount,
            "testEntries" to testCount,
            "maxEntries" to MAX_ENTRIES,
            "timestamp" to now
        )
    }

    private fun evictIfNeeded(now: Long) {
        if (entries.size <= MAX_ENTRIES) return
        // 1. Remove expired entries first
        val expired = entries.values.filter { it.expiresAt > 0L && now >= it.expiresAt }.map { it.key }
        expired.forEach { entries.remove(it) }
        if (entries.size <= MAX_ENTRIES) return
        // 2. Evict oldest non-failover entries by updatedAt (LRU)
        val overflow = entries.size - MAX_ENTRIES
        entries.values
            .filter { !it.key.startsWith(FAILOVER_PREFIX) }
            .sortedBy { it.updatedAt }
            .take(overflow)
            .forEach { entries.remove(it.key) }
    }

    private fun schedulePersist() {
        val file = stateFile ?: return
        synchronized(persistLock) {
            persistJob?.cancel()
            persistJob = storeScope.launch {
                delay(300L)
                persistNow(file)
            }
        }
    }

    private fun persistNow(file: File) {
        runCatching {
            val now = System.currentTimeMillis()
            val snapshot = entries.values.filter {
                !it.key.startsWith("test:") && (it.expiresAt == 0L || it.expiresAt > now)
            }
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(gson.toJson(snapshot), Charsets.UTF_8)
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        }.onFailure {
            AppLogger.warn("StateStore", "E8002", "Failed to persist state_store.json: ${it.message}")
        }
    }
}
