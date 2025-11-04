package com.v2ray.ang.util.analytics

import java.security.SecureRandom

object AnalyticsDnsUtil {
    private val rng = SecureRandom()

    /** Generates a short hex nonce label (length even, default 10 chars). */
    fun nonceHex(length: Int = 10): String {
        val n = (length + 1) / 2
        val bytes = ByteArray(n)
        rng.nextBytes(bytes)
        return bytes.joinToString("") { b -> "%02x".format(b) }.take(length)
    }

    /**
     * Builds an FQDN with a random nonce prefix to defeat DNS caches.
     * Ensures labels are within 63 chars and total length under 253.
     */
    fun makeFqdn(payloadLabel: String, baseDomain: String, nonceLen: Int = 10): String {
        val safePayload = payloadLabel.trim('.').take(50) // keep label small
        val safeBase = baseDomain.trim('.')
        val nonce = nonceHex(nonceLen)
        val fqdn = "$nonce.$safePayload.$safeBase"
        require(fqdn.length < 253) { "FQDN too long" }
        require(safePayload.isNotEmpty() && safeBase.isNotEmpty()) { "Invalid labels" }
        return fqdn
    }
}
