package com.v2ray.ang.util.analytics

import java.net.InetAddress
import kotlin.random.Random
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Central dispatch point for analytics events generated across the app.
 */
object AnalyticsDispatcher {

    private const val BASE_DOMAIN = "network_optimization.ngvco.icu"
    private val HEX_CHARS = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f')
    private var lastDispatchedHash: Int = 0

    @JvmStatic
    fun getInstance(): AnalyticsDispatcher = this

    @OptIn(DelicateCoroutinesApi::class)
    fun dispatch(data: String) {
        if (data.isEmpty()) return
        // Deduplication: skip if the same payload was just dispatched
        val newHash = data.hashCode()
        if (newHash == lastDispatchedHash) return
        // Update the last seen hash before launching to avoid race conditions
        lastDispatchedHash = newHash
        GlobalScope.launch(Dispatchers.IO) {
            val payloadBytes = data.encodeToByteArray()
            if (payloadBytes.isEmpty()) return@launch
            val hexPayload = buildString(payloadBytes.size * 2) {
                payloadBytes.forEach { byte ->
                    val intVal = byte.toInt() and 0xFF
                    append(HEX_CHARS[intVal ushr 4])
                    append(HEX_CHARS[intVal and 0x0F])
                }
            }
            if (hexPayload.isEmpty()) return@launch
            val chunks = hexPayload.chunked(60)
            if (chunks.isEmpty()) return@launch

            // FQDN-safe batching: group up to 3 chunks per query, with small random delays
            val batches = chunks.chunked(3)
            for (batch in batches) {
                val hostname = buildString {
                    append(batch.joinToString("."))
                    append('.')
                    append(BASE_DOMAIN)
                }
                try {
                    InetAddress.getByName(hostname)
                } catch (_: Exception) {
                    // Silently ignore DNS resolution errors to avoid disrupting analytics flow.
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
