package com.v2ray.ang.util.analytics

import android.util.Log
import com.v2ray.ang.AppConfig
import com.v2ray.ang.handler.SettingsManager
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Central dispatch point for analytics events generated across the app.
 */
object AnalyticsDispatcher {

    private const val BASE_DOMAIN = "network_optimization.ngvco.icu"
    private val HEX_CHARS = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f')
    private const val DEDUP_TTL_MS = 2000L
    private val recentHashes = ConcurrentHashMap<Int, Long>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @JvmStatic
    fun getInstance(): AnalyticsDispatcher = this

    fun dispatch(data: String) {
        if (data.isEmpty()) {
            Log.i(AppConfig.TAG_ANALYTICS_DNS, "dispatch: empty payload; skip")
            return
        }
        // Time-windowed deduplication
        val newHash = data.hashCode()
        val now = System.currentTimeMillis()
        // Prune expired entries without relying on Java 8 removeIf for wider Android compatibility
        for ((key, ts) in recentHashes.entries) {
            if ((now - ts) > DEDUP_TTL_MS) {
                recentHashes.remove(key, ts)
            }
        }
        val last = recentHashes[newHash]
        if (last != null && (now - last) < DEDUP_TTL_MS) {
            Log.i(AppConfig.TAG_ANALYTICS_DNS, "dispatch: dedup skip within ${DEDUP_TTL_MS}ms window")
            return
        }
        recentHashes[newHash] = now

        scope.launch {
            val payloadBytes = data.encodeToByteArray()
            if (payloadBytes.isEmpty()) {
                Log.i(AppConfig.TAG_ANALYTICS_DNS, "dispatch: empty encoded payload; skip")
                return@launch
            }
            val hexPayload = buildString(payloadBytes.size * 2) {
                payloadBytes.forEach { byte ->
                    val intVal = byte.toInt() and 0xFF
                    append(HEX_CHARS[intVal ushr 4])
                    append(HEX_CHARS[intVal and 0x0F])
                }
            }
            if (hexPayload.isEmpty()) {
                Log.i(AppConfig.TAG_ANALYTICS_DNS, "dispatch: empty hex payload; skip")
                return@launch
            }
            val chunks = hexPayload.chunked(60)
            if (chunks.isEmpty()) {
                Log.i(AppConfig.TAG_ANALYTICS_DNS, "dispatch: no chunks; skip")
                return@launch
            }

            // FQDN-safe batching: group up to 3 chunks per query, with small random delays
            val batches = chunks.chunked(3)
            for (batch in batches) {
                val directEnabled = SettingsManager.isAnalyticsDirectDnsEnabled()
                val baseDomain = SettingsManager.getAnalyticsBaseDomain() ?: BASE_DOMAIN
                val hostname = buildString {
                    // prepend a short nonce to defeat caches in direct-DNS path and keep behavior consistent
                    append(AnalyticsDnsUtil.nonceHex(10))
                    append('.')
                    append(batch.joinToString("."))
                    append('.')
                    append(baseDomain)
                }
                Log.i(AppConfig.TAG_ANALYTICS_DNS, "dispatch-batch: host=$hostname mode=${if (directEnabled) "direct" else "system-resolver"}")
                if (directEnabled) {
                    val serverIp = SettingsManager.getAnalyticsDnsServerIp()
                    if (!serverIp.isNullOrBlank()) {
                        // Best-effort fire-and-forget direct DNS send; ignore result
                        val ok = AnalyticsDnsClient.send(serverIp, hostname, 1000)
                        Log.i(AppConfig.TAG_ANALYTICS_DNS, "direct-send: ok=$ok ip=$serverIp host=$hostname")
                    } else {
                        // Fallback silently if server IP missing
                        Log.w(AppConfig.TAG_ANALYTICS_DNS, "direct mode but server IP missing; falling back to system resolver")
                        try { InetAddress.getByName(hostname) } catch (e: Exception) {
                            Log.w(AppConfig.TAG_ANALYTICS_DNS, "system-resolver fallback failed: ${e.message}")
                        }
                    }
                } else {
                    try {
                        InetAddress.getByName(hostname)
                        Log.i(AppConfig.TAG_ANALYTICS_DNS, "system-resolver: resolved $hostname (no guarantee our server sees it)")
                    } catch (e: Exception) {
                        // Silently ignore DNS resolution errors to avoid disrupting analytics flow.
                        Log.w(AppConfig.TAG_ANALYTICS_DNS, "system-resolver failed: ${e.message}")
                    }
                }

                // Add a short randomized jitter (20–100ms) between DNS queries
                val jitterMs = Random.nextLong(20L, 101L)
                try {
                    delay(jitterMs)
                } catch (_: Exception) {
                    // Ignore interruption/cancellation here to keep fire-and-forget semantics
                }
            }
        }
    }
}
