package io.nekohasekai.sfa.subscription

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Bounded, declarative script interpreter; no eval, Java bridge, network or filesystem API. */
object OverrideEngine {
    const val MAX_CONFIG = 4 * 1024 * 1024
    const val MAX_SCRIPT = 256 * 1024
    private const val MAX_DEPTH = 64
    private val excluded = setOf("direct", "block", "dns", "selector", "urltest")

    private fun string(o: JsonObject, key: String): String? = (o[key] as? JsonPrimitive)?.content
    private fun parse(text: String, limit: Int): JsonObject {
        require(text.toByteArray(Charsets.UTF_8).size <= limit) { "JSON exceeds size limit" }
        var depth = 0
        var quoted = false
        var escaped = false
        for (c in text) {
            if (quoted) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') quoted = false
            } else when (c) {
                '"' -> quoted = true
                '{', '[' -> { depth++; require(depth <= MAX_DEPTH) { "JSON nesting limit exceeded" } }
                '}', ']' -> { depth--; require(depth >= 0) { "Invalid JSON" } }
            }
        }
        require(depth == 0 && !quoted) { "Invalid JSON" }
        return Json.parseToJsonElement(text).jsonObject
    }

    private fun merge(target: JsonElement?, patch: JsonElement): JsonElement {
        if (patch !is JsonObject) return patch
        val result = (target as? JsonObject)?.toMutableMap() ?: mutableMapOf()
        for ((key, value) in patch) {
            if (value == JsonNull) result.remove(key)
            else result[key] = merge(result[key], value)
        }
        return JsonObject(result)
    }

    fun custom(raw: String, script: String): String {
        val source = parse(raw, MAX_CONFIG)
        val spec = parse(script, MAX_SCRIPT)
        require(spec.keys == setOf("version", "patch") && spec["version"] == JsonPrimitive(1)) {
            "Expected override script version 1 with a JSON merge patch"
        }
        val patch = spec["patch"] as? JsonObject ?: error("patch must be a JSON object")
        val result = merge(source, patch).toString()
        parse(result, MAX_CONFIG)
        return result
    }

    fun builtin(raw: String, template: String, profileName: String): String {
        val source = parse(raw, MAX_CONFIG)
        val root = parse(template, MAX_CONFIG).toMutableMap()
        val groups = root.getValue("outbounds").jsonArray.map { it.jsonObject }
        val reserved = groups.mapNotNull { string(it, "tag") }.toMutableSet()
        val sourceNodes = source.getValue("outbounds").jsonArray.map { it.jsonObject }
            .filter { string(it, "type") !in excluded }
        require(sourceNodes.isNotEmpty() && sourceNodes.size <= 2048) { "Expected 1–2048 sing-box proxy outbounds" }
        val names = linkedMapOf<String, String>()
        val prefix = "星-" + profileName.removePrefix("星-").take(64) + "-"
        for (node in sourceNodes) {
            val tag = string(node, "tag") ?: error("Proxy outbound missing tag")
            require(tag.isNotBlank() && !names.containsKey(tag)) { "Duplicate or empty node tag" }
            val initial = if (tag.startsWith("星-")) tag else prefix + tag
            var name = initial
            var n = 2
            while (!reserved.add(name)) { name = initial + "-" + n; n++ }
            names[tag] = name
        }
        val nodes = sourceNodes.map { node ->
            val map = node.toMutableMap()
            map["tag"] = JsonPrimitive(names.getValue(string(node, "tag")!!))
            string(node, "detour")?.let { detour ->
                val target = names[detour] ?: source["outbounds"]?.jsonArray?.map { it.jsonObject }
                    ?.firstOrNull { string(it, "tag") == detour && string(it, "type") == "direct" }
                    ?.let { "🇨🇳 全局直连" }
                    ?: error("Unsupported proxy detour dependency")
                map["detour"] = JsonPrimitive(target)
            }
            // All node domain resolution uses the template's local DNS tag.
            if (map.containsKey("domain_resolver")) map["domain_resolver"] = JsonPrimitive("local")
            JsonObject(map)
        }
        val tags = names.values.toList()
        val regionPatterns = linkedMapOf(
            "🇯🇵 日本自动" to Regex("🇯🇵|日本|东京|東京|大阪|Japan|Tokyo|Osaka|\\bJP\\b", RegexOption.IGNORE_CASE),
            "🇺🇸 美国自动" to Regex("🇺🇸|美国|美國|洛杉矶|洛杉磯|纽约|紐約|United States|\\bUS\\b|America", RegexOption.IGNORE_CASE),
            "🇸🇬 新加坡自动" to Regex("🇸🇬|新加坡|狮城|獅城|Singapore|\\bSG\\b", RegexOption.IGNORE_CASE),
            "🇭🇰 香港自动" to Regex("🇭🇰|香港|Hong Kong|\\bHK\\b", RegexOption.IGNORE_CASE),
            "🇹🇼 台湾自动" to Regex("🇹🇼|台湾|台灣|臺灣|Taiwan|\\bTW\\b", RegexOption.IGNORE_CASE),
        )
        val members = regionPatterns.mapValues { (_, pattern) ->
            names.filterKeys { pattern.containsMatchIn(it) }.values.toList()
        }
        val missing = members.filterValues { it.isEmpty() }.keys
        fun array(values: List<String>) = JsonArray(values.map { JsonPrimitive(it) })
        val fixed = groups.mapNotNull { group ->
            val tag = string(group, "tag") ?: error("Template group missing tag")
            if (tag in missing) return@mapNotNull null
            val map = group.toMutableMap()
            when (string(group, "type")) {
                "urltest" -> map["outbounds"] = array(if (tag == "🌐 全球自动") tags else members.getValue(tag))
                "selector" -> {
                    val choices = group.getValue("outbounds").jsonArray.map { it.jsonPrimitive.content }
                        .filterNot { it in missing }.toMutableList()
                    if (tag == "手动选择") choices.addAll(tags)
                    map["outbounds"] = array(choices)
                    if (string(group, "default") !in choices) map["default"] = JsonPrimitive(choices.first())
                }
            }
            JsonObject(map)
        }
        root["outbounds"] = JsonArray(fixed + nodes)
        val result = JsonObject(root).toString()
        parse(result, MAX_CONFIG)
        return result
    }
}
