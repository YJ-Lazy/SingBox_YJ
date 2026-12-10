package io.nekohasekai.sfa.subscription

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverrideEngineTest {
    private val source = """{"log":{"level":"info","timestamp":true},"dns":{"servers":[{"tag":"legacy","address":"https://dns.example/dns-query"}]},"outbounds":[{"type":"vless","tag":"JP Tokyo","server":"example.invalid","server_port":443},{"type":"hysteria2","tag":"US New York","server":"example.invalid","server_port":443}]}"""
    private fun template() = java.io.File("src/main/assets/subscription/star-v7.json").readText()

    @Test
    fun mergePatchPreservesAndRemoves() {
        val result = Json.parseToJsonElement(OverrideEngine.custom(source, """{"version":1,"patch":{"log":{"level":"warn","timestamp":null}}}""")).jsonObject
        assertEquals("warn", result.getValue("log").jsonObject.getValue("level").jsonPrimitive.content)
        assertFalse(result.getValue("log").jsonObject.containsKey("timestamp"))
        assertEquals(2, result.getValue("outbounds").jsonArray.size)
    }

    @Test
    fun builtinKeepsRulesAndBuildsValidReferences() {
        val result = Json.parseToJsonElement(OverrideEngine.builtin(source, template(), "Test")).jsonObject
        val outbounds = result.getValue("outbounds").jsonArray.map { it.jsonObject }
        val tags = outbounds.map { it.getValue("tag").jsonPrimitive.content }
        assertEquals(tags.size, tags.toSet().size)
        assertTrue(tags.contains("星-Test-JP Tokyo"))
        assertTrue(tags.contains("星-Test-US New York"))
        assertFalse(tags.contains("🇭🇰 香港自动"))
        for (outbound in outbounds) {
            val members = outbound["outbounds"]?.jsonArray ?: continue
            assertTrue(members.isNotEmpty())
            assertTrue(members.all { it.jsonPrimitive.content in tags })
            outbound["default"]?.let { default -> assertTrue(default in members) }
        }
        assertEquals(21, result.getValue("route").jsonObject.getValue("rules").jsonArray.size)
        assertEquals(25, result.getValue("route").jsonObject.getValue("rule_set").jsonArray.size)
        val dnsServers = result.getValue("dns").jsonObject.getValue("servers").jsonArray
        assertTrue(dnsServers.all { it.jsonObject.containsKey("type") })
        assertTrue(dnsServers.none { it.jsonObject.containsKey("address") })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectUnknownScriptVersion() {
        OverrideEngine.custom(source, """{"version":2,"patch":{}}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectDeepScript() {
        OverrideEngine.custom(source, """{"version":1,"patch":{"a":""" + "[".repeat(70) + "0" + "]".repeat(70) + "}}")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectDuplicateTags() {
        OverrideEngine.builtin("""{"outbounds":[{"type":"vless","tag":"same"},{"type":"vless","tag":"same"}]}""", template(), "Test")
    }
}
