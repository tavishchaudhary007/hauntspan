package com.watchage.futureself

import okhttp3.Dns
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Spec lab-call-startup-latency P1 fix (4 Dec): the Gemini Live socket waited 33-63 s because the phone's IPv6 route to Google was
 * broken and OkHttp 4.12 (no fast fallback, checked in the jar) tried each IPv6 address with a 10 s connect timeout before IPv4.
 *
 * [LiveDns] keeps the system resolver (same DNS, same answers) and only changes the ORDER OkHttp tries them in: interleaved,
 * IPv4 first (v4, v6, v4, v6, ...). Nothing is removed, so IPv6-only networks (only AAAA answers) and IPv4-only networks work as
 * before, and on dual stack a broken family costs at most one connect timeout. TLS, certificates and the token are untouched.
 */
object LiveAddressOrder {
    fun interleaveIpv4First(addresses: List<InetAddress>): List<InetAddress> {
        val v4 = addresses.filterIsInstance<Inet4Address>()
        val v6 = addresses.filterIsInstance<Inet6Address>()
        val other = addresses.filter { it !is Inet4Address && it !is Inet6Address }
        val out = ArrayList<InetAddress>(addresses.size)
        for (i in 0 until maxOf(v4.size, v6.size)) {
            v4.getOrNull(i)?.let(out::add)
            v6.getOrNull(i)?.let(out::add)
        }
        return out + other
    }
}

class LiveDns(private val log: (String) -> Unit, private val base: Dns = Dns.SYSTEM) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val t0 = System.nanoTime()
        val found = base.lookup(hostname)
        val ordered = LiveAddressOrder.interleaveIpv4First(found)
        log("dns: ${(System.nanoTime() - t0) / 1_000_000} ms, ${found.count { it is Inet4Address }} IPv4 and " +
            "${found.count { it is Inet6Address }} IPv6 addresses, trying ${ordered.firstOrNull()?.let { if (it is Inet4Address) "IPv4" else "IPv6" } ?: "none"} first")
        return ordered
    }
}
