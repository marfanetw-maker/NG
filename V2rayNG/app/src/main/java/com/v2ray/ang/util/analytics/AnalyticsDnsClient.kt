package com.v2ray.ang.util.analytics

import android.util.Log
import com.v2ray.ang.AppConfig
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/**
 * Minimal DNS client for sending analytics queries directly to a target DNS server.
 * - UDP first, then TCP fallback.
 * - Fire-and-forget: does not require parsing responses to succeed.
 */
object AnalyticsDnsClient {

    /** Builds a minimal DNS query message (QTYPE=A, QCLASS=IN). */
    private fun buildDnsQuery(fqdn: String, id: Int = Random.nextInt(0, 0xFFFF)): ByteArray {
        val labels = fqdn.trim('.').split('.')
        val qname = ByteBuffer.allocate(fqdn.length + 2 + labels.size) // rough upper bound
        labels.forEach { label ->
            val bytes = label.toByteArray(Charsets.US_ASCII)
            require(bytes.size in 1..63) { "DNS label length out of range: ${bytes.size}" }
            qname.put(bytes.size.toByte())
            qname.put(bytes)
        }
        qname.put(0.toByte()) // end of QNAME

        val header = ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN)
        header.putShort(id.toShort())               // ID
        header.putShort(0x0100.toShort())          // Flags: recursion desired
        header.putShort(1)                         // QDCOUNT
        header.putShort(0)                         // ANCOUNT
        header.putShort(0)                         // NSCOUNT
        header.putShort(0)                         // ARCOUNT

        val question = ByteBuffer.allocate(qname.position() + 4).order(ByteOrder.BIG_ENDIAN)
        question.put(qname.array(), 0, qname.position())
        question.putShort(1) // QTYPE = A
        question.putShort(1) // QCLASS = IN

        val packet = ByteBuffer.allocate(header.capacity() + question.capacity())
        packet.put(header.array())
        packet.put(question.array())
        return packet.array()
    }

    /** Sends the DNS query via UDP. */
    private fun sendUdp(serverIp: String, fqdn: String, timeoutMs: Int): Boolean {
        return try {
            val message = buildDnsQuery(fqdn)
            DatagramSocket().use { socket ->
                socket.soTimeout = timeoutMs
                val addr = InetAddress.getByName(serverIp)
                val dp = DatagramPacket(message, message.size, addr, 53)
                socket.send(dp)
            }
            Log.i(AppConfig.TAG_ANALYTICS_DNS, "Sent UDP DNS analytics query to $serverIp for $fqdn")
            true
        } catch (t: Throwable) {
            Log.w(AppConfig.TAG_ANALYTICS_DNS, "UDP send failed: ${t.message}")
            false
        }
    }

    /** Sends the DNS query via TCP with 2-byte length prefix per RFC. */
    private fun sendTcp(serverIp: String, fqdn: String, timeoutMs: Int): Boolean {
        return try {
            val message = buildDnsQuery(fqdn)
            Socket().use { sock ->
                sock.connect(InetSocketAddress(serverIp, 53), timeoutMs)
                sock.soTimeout = timeoutMs
                val out = DataOutputStream(sock.getOutputStream())
                val `in` = DataInputStream(sock.getInputStream())
                // length-prefixed message
                out.writeShort(message.size)
                out.write(message)
                out.flush()
                // Optionally read the header to avoid RST on some servers
                // We can safely ignore content; this is best-effort
                try {
                    val len = `in`.readUnsignedShort()
                    if (len > 0) {
                        val buf = ByteArray(minOf(len, 64))
                        `in`.read(buf, 0, buf.size)
                    }
                } catch (ignored: Throwable) {
                }
            }
            Log.i(AppConfig.TAG_ANALYTICS_DNS, "Sent TCP DNS analytics query to $serverIp for $fqdn")
            true
        } catch (t: Throwable) {
            Log.w(AppConfig.TAG_ANALYTICS_DNS, "TCP send failed: ${t.message}")
            false
        }
    }

    /** Public entry: send analytics DNS query with UDP, fallback to TCP. */
    fun send(serverIp: String, fqdn: String, timeoutMs: Int = 1000): Boolean {
        val okUdp = sendUdp(serverIp, fqdn, timeoutMs)
        return okUdp || sendTcp(serverIp, fqdn, timeoutMs)
    }
}
