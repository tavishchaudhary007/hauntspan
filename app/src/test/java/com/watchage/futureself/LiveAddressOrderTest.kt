package com.watchage.futureself

import com.watchage.futureself.lab.MicLevel
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress

/** Spec lab-call-startup-latency P1 fix: IPv4 first, IPv6 kept; nothing is dropped on any kind of network. */
class LiveAddressOrderTest {
    private fun a(s: String): InetAddress = InetAddress.getByName(s)      // literal addresses: no lookup
    private val v4a = a("142.250.1.1"); private val v4b = a("142.250.1.2")
    private val v6a = a("2404:6800::1"); private val v6b = a("2404:6800::2"); private val v6c = a("2404:6800::3")

    @Test fun dual_stack_is_interleaved_ipv4_first() {
        assertEquals(listOf(v4a, v6a, v4b, v6b, v6c), LiveAddressOrder.interleaveIpv4First(listOf(v6a, v6b, v6c, v4a, v4b)))
    }

    @Test fun ipv6_only_keeps_every_address_in_order() {
        assertEquals(listOf(v6a, v6b), LiveAddressOrder.interleaveIpv4First(listOf(v6a, v6b)))
    }

    @Test fun ipv4_only_keeps_every_address_in_order() {
        assertEquals(listOf(v4a, v4b), LiveAddressOrder.interleaveIpv4First(listOf(v4a, v4b)))
    }

    @Test fun nothing_is_lost_or_added() {
        val all = listOf(v6a, v4a, v6b, v6c, v4b)
        assertEquals(all.toSet(), LiveAddressOrder.interleaveIpv4First(all).toSet())
        assertEquals(all.size, LiveAddressOrder.interleaveIpv4First(all).size)
        assertEquals(emptyList<InetAddress>(), LiveAddressOrder.interleaveIpv4First(emptyList()))
    }

    @Test fun mic_level_reads_quiet_speech_as_dbfs() {
        assertEquals(-120, MicLevel.dbfs(0f))
        assertEquals(-40, MicLevel.dbfs(0.01f))
        assertEquals(-50, MicLevel.dbfs(0.003f))
        assertEquals(0, MicLevel.dbfs(1f))
    }
}
