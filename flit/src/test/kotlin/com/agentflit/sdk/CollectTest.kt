package com.agentflit.sdk

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

internal class MemoryStore : KeyStore {
    val values = mutableMapOf<String, String>()
    override fun read(name: String) = values[name]
    override fun write(name: String, value: String): Boolean { values[name] = value; return true }
}

internal class FakeTransport : Transport {
    var status = 200
    var reply = """{"data":{"visit_token":"vt_1","device_key":"flit_dk_1","expires_in":1800},"errors":[]}"""
    var failure: FlitException? = null
    val sent = mutableListOf<JSONObject>()
    val urls = mutableListOf<String>()

    override fun post(body: String, url: String): Pair<Int, String> {
        urls += url
        sent += JSONObject(body)
        failure?.let { throw it }
        return status to reply
    }
}

internal data class FakeDevice(
    override val osVersion: String = "14",
    override val model: String = "Pixel 8",
    override val manufacturer: String = "Google",
    override val androidId: String? = "9774d56d682e549c",
    override val app: Map<String, String>? = mapOf("id" to "com.example.bank", "version" to "3.1.0", "build" to "412"),
    override val languages: List<String> = listOf("en-NG", "en"),
    override val timeZoneId: String = "Africa/Lagos",
    override val utcOffsetMinutes: Int = 60,
    override val cpuCount: Int = 8,
    override val memoryMegabytes: Int = 7600,
    override val screen: Map<String, Double>? = mapOf("width" to 1080.0, "height" to 2400.0, "pixel_ratio" to 2.625),
    override val integrity: Map<String, Boolean> = mapOf(
        "jailbroken" to false, "emulator" to false, "debugger" to false, "hooking" to false, "cloned_app" to false,
    ),
) : Device

class CollectTest {
    private val endpoint = "https://api.example.test/api/v1/collect"

    private fun collector(transport: FakeTransport, store: MemoryStore = MemoryStore(), device: FakeDevice = FakeDevice()) =
        Collector(transport, store, device)

    @Test
    fun itSendsWhatTheServerExpectsOfANativeSdk() {
        val transport = FakeTransport()

        val visit = collector(transport).collect("flit_pk_test", endpoint)

        assertEquals(Visit("vt_1", "flit_dk_1", 1800), visit)
        assertEquals(listOf(endpoint), transport.urls)
        val body = transport.sent[0]
        assertEquals("flit_pk_test", body.getString("key"))
        assertEquals("android", body.getJSONObject("sdk").getString("platform"))
        assertEquals(Flit.VERSION, body.getJSONObject("sdk").getString("version"))
        assertEquals("com.example.bank", body.getJSONObject("app").getString("id"))
        assertEquals("412", body.getJSONObject("app").getString("build"))
        assertFalse("there is no key before the first collection", body.has("device_key"))

        val signals = body.getJSONObject("signals")
        assertEquals("android", signals.getString("os"))
        assertEquals("14", signals.getString("os_version"))
        assertEquals("Pixel 8", signals.getString("model"))
        assertEquals("Google", signals.getString("manufacturer"))
        assertEquals(JSONArray(listOf("en-NG", "en")).toString(), signals.getJSONArray("languages").toString())
        assertEquals("Africa/Lagos", signals.getString("timezone"))
        // Minutes east of UTC. A browser's convention would have said -60.
        assertEquals(60, signals.getInt("utc_offset_minutes"))
        assertEquals(8, signals.getInt("cpu_count"))
        assertEquals(7600, signals.getInt("memory_mb"))
        assertEquals(1080.0, signals.getJSONObject("screen").getDouble("width"), 0.0)
        assertEquals("bank/3.1.0 (Android 14; Pixel 8) Flit/${Flit.VERSION}", signals.getString("user_agent"))
        assertFalse(signals.getJSONObject("integrity").getBoolean("jailbroken"))
    }

    @Test
    fun theDeviceKeyIsKeptAndSentNextTime() {
        val transport = FakeTransport()
        val store = MemoryStore()

        collector(transport, store).collect("k", endpoint)
        collector(transport, store).collect("k", endpoint)

        assertEquals("flit_dk_1", store.read(Collector.DEVICE_KEY))
        assertEquals("flit_dk_1", transport.sent[1].getString("device_key"))
    }

    @Test
    fun theAndroidIdNeverLeavesThePhone() {
        val transport = FakeTransport()
        val device = FakeDevice()

        collector(transport, MemoryStore(), device).collect("k", endpoint)

        assertFalse(transport.sent[0].toString().contains(device.androidId!!))
        val install = transport.sent[0].getJSONObject("signals").getString("install_id")
        assertEquals(40, install.length)
        assertTrue(install.all { it in "0123456789abcdef" })
    }

    @Test
    fun theInstallIdIsStableForAnAppAndDifferentBetweenApps() {
        val device = FakeDevice()
        val other = device.copy(app = mapOf("id" to "com.example.wallet"))
        val store = MemoryStore()

        assertEquals(Signals.installId(device, store), Signals.installId(device, store))
        // FLIT must not be able to link one developer's two apps on a phone.
        assertNotEquals(Signals.installId(device, store), Signals.installId(other, store))
    }

    @Test
    fun withNoAndroidIdARandomOneIsMadeOnceAndKept() {
        val device = FakeDevice(androidId = null)
        val store = MemoryStore()

        val first = Signals.installId(device, store)

        assertNotNull(store.read(Collector.INSTALL_SEED))
        assertEquals(first, Signals.installId(device, store))
        assertNotEquals(first, Signals.installId(device, MemoryStore()))
    }

    @Test
    fun aRefusalCarriesFlitsReason() {
        val transport = FakeTransport().apply {
            status = 400
            reply = """{"data":null,"errors":[{"code":"collect_key_exist","path":"key","text":"Must refer to an application's collection key"}]}"""
        }

        try {
            collector(transport).collect("flit_pk_wrong", endpoint)
            fail("a refusal should throw")
        } catch (refused: FlitException.Refused) {
            assertEquals(400, refused.status)
            assertEquals("Must refer to an application's collection key", refused.message)
        }
    }

    @Test
    fun aReplyWithNoTokenOrThatIsNotJsonIsARefusalNotACrash() {
        for (reply in listOf("""{"data":{"device_key":"flit_dk_1"},"errors":[]}""", "<html>Bad gateway</html>", "")) {
            val transport = FakeTransport().apply { this.reply = reply }
            try {
                collector(transport).collect("k", endpoint)
                fail("a reply with no token should throw")
            } catch (refused: FlitException.Refused) {
                assertEquals("Collection failed", refused.message)
            }
        }
    }

    @Test
    fun anUnreachableServerIsReportedAsThatAndKeepsNothing() {
        val transport = FakeTransport().apply { failure = FlitException.Unreachable("timeout") }
        val store = MemoryStore()

        try {
            collector(transport, store).collect("k", endpoint)
            fail("an unreachable server should throw")
        } catch (unreachable: FlitException.Unreachable) {
            assertEquals("timeout", unreachable.message)
        }
        assertNull(store.read(Collector.DEVICE_KEY))
    }

    @Test
    fun anEmptyKeyIsRefusedBeforeAnythingIsSent() {
        val transport = FakeTransport()

        try {
            collector(transport).collect("  ", endpoint)
            fail("an empty key should throw")
        } catch (_: FlitException.MissingKey) {
        }
        assertTrue(transport.sent.isEmpty())
    }
}
