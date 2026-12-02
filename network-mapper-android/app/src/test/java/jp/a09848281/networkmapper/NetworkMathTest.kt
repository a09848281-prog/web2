package jp.a09848281.networkmapper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkMathTest {
    @Test
    fun calculatesTypicalHomeWifiRange() {
        val hosts = NetworkMath.hostAddresses("192.168.1.25", 24, 512)
        assertEquals(253, hosts.size)
        assertEquals("192.168.1.1", hosts.first())
        assertEquals("192.168.1.254", hosts.last())
        assertTrue("192.168.1.25" !in hosts)
    }

    @Test
    fun calculatesSmallSubnetWithoutNetworkAndBroadcast() {
        assertEquals(listOf("10.0.0.2"), NetworkMath.hostAddresses("10.0.0.1", 30, 512))
    }

    @Test
    fun limitsVeryLargeSubnet() {
        val hosts = NetworkMath.hostAddresses("10.1.0.12", 16, 512)
        assertEquals(512, hosts.size)
        assertEquals("10.1.0.1", hosts.first())
    }

    @Test
    fun formatsSubnetCidr() {
        assertEquals("192.168.10.0/24", NetworkMath.subnetCidr("192.168.10.24", 24))
    }
}
