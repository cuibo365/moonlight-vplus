package com.limelight.utils.easytier

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tomlj.Toml

class LanDirectConfigTest {
    private val hostKey = "85".repeat(32)
    private val record = LanEnrollmentRecord(
        "test-host", "01".repeat(32), "02".repeat(32), "25".repeat(32),
        "lan-test", hostKey, "100.79.12.1", "100.79.12.3",
        "udp://discovery.example:11010", 51000, "test-store", "test-key",
        listOf("tcp://discovery.example:11010", "udp://backup.example:11010")
    )

    @Test
    fun bootstrapForwardsOnlyDiscoveryAndLeavesGameStreamToThePatch() {
        val credentialPath = "/private/test-\"credential\\file.json"
        val toml = Toml.parse(
            LanDirectConfig.renderBootstrap(
                "vplus-lan-00000000-0000-4000-8000-000000000000", record,
                ByteArray(32) { 7 }, credentialPath, "127.0.0.11"
            )
        )
        assertFalse(toml.hasErrors())
        assertEquals(credentialPath, toml.getString("credential_file"))
        assertEquals("100.79.12.3/24", toml.getString("ipv4"))
        assertEquals(listOf("udp://0.0.0.0:0", "tcp://0.0.0.0:0"), toml.getArray("listeners")?.toList())
        assertTrue(toml.getBoolean("flags.no_tun") == true)
        assertTrue(toml.getBoolean("flags.p2p_only") == true)
        assertTrue(toml.getBoolean("flags.disable_relay_data") == true)
        assertTrue(toml.getBoolean("flags.enable_ipv6") == true)
        // Fork-only strict-data section is gone: upstream peers never understood it.
        assertNull(toml.get("experimental_strict_data"))
        assertNull(toml.get("network_identity.network_secret"))
        val discovery = requireNotNull(toml.getArray("peer"))
        assertEquals(2, discovery.size())
        assertEquals(record.discoveryPeer, discovery.getTable(0)?.getString("uri"))
        val forwards = requireNotNull(toml.getArray("port_forward"))
        assertEquals(1, forwards.size())
        val only = requireNotNull(forwards.getTable(0))
        assertEquals("tcp", only.getString("proto"))
        assertEquals("127.0.0.11:12011", only.getString("bind_addr"))
        assertEquals("100.79.12.1:12011", only.getString("dst_addr"))
    }

    @Test
    fun forwardPatchDerivesSunshinePortsFromTheDiscoveredWebUiPort() {
        val forwards = JSONArray(LanDirectConfig.forwardsJson("127.0.0.11", "100.79.12.1", 51001))
        assertEquals(8, forwards.length())
        val patched = (0 until forwards.length()).map { index ->
            val entry = forwards.getJSONObject(index)
            val port = entry.getString("bind_addr").substringAfter(':').toInt()
            assertEquals("127.0.0.11:$port", entry.getString("bind_addr"))
            assertEquals("100.79.12.1:$port", entry.getString("dst_addr"))
            entry.getString("proto") to port
        }
        assertEquals(
            listOf("tcp" to 50995, "tcp" to 51000, "tcp" to 51001, "tcp" to 51021,
                "udp" to 51009, "udp" to 51010, "udp" to 51011, "udp" to 51012),
            patched
        )
    }

    /**
     * PIN pairing is the reason the Web UI port has to be forwarded: the handshake runs on HTTP
     * (base) and HTTPS (base-5), while `GET/POST /api/pin` runs on the Web UI port itself.
     */
    @Test
    fun forwardPatchCoversEveryPortPinPairingNeeds() {
        val webUiPort = 51001
        val httpPort = LanDirectConfig.httpPortFor(webUiPort)
        val ports = LanDirectConfig.forwardPorts(webUiPort)
        assertEquals(51000, httpPort)
        assertTrue(ports.contains("tcp" to httpPort + LanDirectConfig.HTTPS_OFFSET))
        assertTrue(ports.contains("tcp" to httpPort))
        assertTrue(ports.contains("tcp" to webUiPort))
        assertTrue(ports.contains("tcp" to httpPort + 21))
        assertEquals(webUiPort, LanDirectConfig.webUiPortFor(httpPort))
    }

    @Test
    fun loopbackLeaseCoversOnlyTheHostRange() {
        assertTrue(LanDirectConfig.isDirectLoopback("127.0.0.3"))
        assertTrue(LanDirectConfig.isDirectLoopback("127.0.0.254"))
        assertFalse(LanDirectConfig.isDirectLoopback("127.0.0.1"))
        assertFalse(LanDirectConfig.isDirectLoopback("127.0.0.2"))
        assertFalse(LanDirectConfig.isDirectLoopback("127.0.0.255"))
        assertFalse(LanDirectConfig.isDirectLoopback("100.79.12.1"))
        assertFalse(LanDirectConfig.isDirectLoopback(null))
    }
}
