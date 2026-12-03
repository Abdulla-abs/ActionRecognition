package com.wpsky.action.cli

import com.wpsky.action.*
import kotlinx.serialization.json.*
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.system.exitProcess

private const val MAX_BYTES = 8192
private val idPattern = Regex("[0-9A-F]{8}")
private val scenePattern = Regex("[a-z][a-z0-9_]{0,63}")

data class Validation(val exitCode: Int, val report: JsonObject)

/** Validation only. This function neither rewrites files nor estimates recognition accuracy. */
fun validate(bytes: ByteArray, contractBytes: ByteArray? = null): Validation {
    fun failure(code: String, path: String = "$") = Validation(1, buildJsonObject {
        put("status", "invalid"); put("code", code); put("path", path)
        put("summary", "动作文件或游戏契约校验失败")
    })
    if (bytes.isEmpty() || bytes.size > MAX_BYTES) return failure("FILE_SIZE")
    val loaded = ActionFileLoader.load(bytes)
    if (loaded is ActionFileResult.Invalid) return Validation(1, buildJsonObject {
        put("status", "invalid"); put("code", "SDK_INVALID")
        put("summary", "SDK 无法加载动作文件")
        putJsonArray("diagnostics") { loaded.diagnostics.forEach { d -> add(buildJsonObject {
            put("stage", d.stage); put("code", d.code); put("path", d.path); put("warning", d.warning)
        }) } }
    })
    val actions = (loaded as ActionFileResult.Loaded).actions
    val scene = actions.scenes.singleOrNull() ?: return failure("SINGLE_SCENE_REQUIRED")
    if (!scenePattern.matches(scene.id)) return failure("SCENE_ID")
    val outputs = actions.outputs
    if (outputs.size !in 1..16 || scene.outputs.map { it.id }.toSet() != outputs.map { it.id }.toSet())
        return failure("OUTPUT_SET")
    if (outputs.any { it.kind != ActionOutputKind.Event }) return failure("EVENT_ONLY")
    if (outputs.any { !idPattern.matches(it.id) } || outputs.map { it.id }.distinct().size != outputs.size)
        return failure("OUTPUT_ID")
    if (contractBytes != null) {
        if (contractBytes.size > MAX_BYTES) return failure("CONTRACT_SIZE")
        val contract = try { strictContract(contractBytes) } catch (_: IllegalArgumentException) { return failure("CONTRACT_INVALID") }
        if (contract.first != scene.id) return failure("SCENE_MISMATCH")
        if (!outputs.map { it.id }.containsAll(contract.second)) return failure("INPUT_MISSING")
    }
    val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    return Validation(0, buildJsonObject {
        put("status", if (contractBytes == null) "loadable" else "bindable")
        put("toolVersion", "1"); put("sdkVersion", "0.2.1"); put("sha256", hash); put("size", bytes.size)
        put("sceneId", scene.id)
        putJsonArray("inputs") { outputs.forEach { add(buildJsonObject { put("id", it.id); put("type", "event") }) } }
        put("summary", if (contractBytes == null) "可加载，尚未检查游戏绑定；识别效果待试玩" else "游戏契约匹配；识别效果待试玩")
    })
}

private fun strictContract(bytes: ByteArray): Pair<String, List<String>> {
    // A streaming parser rejects duplicate keys, including escaped spellings, before Json builds its map.
    val text = bytes.toString(Charsets.UTF_8)
    require(text.toByteArray(Charsets.UTF_8).contentEquals(bytes))
    val reader = ContractReader(text)
    val root = reader.read() as? JsonObject ?: throw IllegalArgumentException("CONTRACT_OBJECT")
    require(root.keys == setOf("format", "version", "sceneId", "inputs"))
    fun string(node: JsonElement?) = (node as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw IllegalArgumentException()
    require(string(root["format"]) == "wpsky.game-input-contract" && root["version"] == JsonPrimitive(1))
    val scene = string(root["sceneId"])
    require(scenePattern.matches(scene))
    val inputs = root["inputs"] as? JsonArray ?: throw IllegalArgumentException()
    require(inputs.size in 1..16)
    val ids = inputs.map {
        val item = it as? JsonObject ?: throw IllegalArgumentException()
        require(item.keys == setOf("id", "type") && string(item["type"]) == "event")
        string(item["id"]).also { id -> require(idPattern.matches(id)) }
    }
    require(ids.distinct().size == ids.size)
    return scene to ids
}

/** Small bounded JSON reader for the tool-owned contract, not an action rule interpreter. */
private class ContractReader(private val text: String) {
    private var index = 0
    private fun whitespace() { while (index < text.length && text[index] in " \t\r\n") index++ }
    fun read(): JsonElement { val value = value(0); whitespace(); require(index == text.length); return value }
    private fun value(depth: Int): JsonElement {
        require(depth <= 8); whitespace(); require(index < text.length)
        return when (text[index]) {
            '{' -> { index++; val items = linkedMapOf<String, JsonElement>(); whitespace()
                if (text.getOrNull(index) != '}') while (true) {
                    whitespace(); val key = string(); require(key !in items); whitespace(); require(text.getOrNull(index++) == ':')
                    items[key] = value(depth + 1); whitespace()
                    if (text.getOrNull(index) != ',') break
                    index++
                }
                require(text.getOrNull(index++) == '}'); JsonObject(items)
            }
            '[' -> { index++; val items = mutableListOf<JsonElement>(); whitespace()
                if (text.getOrNull(index) != ']') while (true) {
                    items += value(depth + 1); whitespace(); if (text.getOrNull(index) != ',') break; index++
                }
                require(text.getOrNull(index++) == ']'); JsonArray(items)
            }
            '"' -> JsonPrimitive(string())
            else -> { val start = index; while (index < text.length && text[index] !in ",]} \t\r\n") index++
                require(index > start); Json.parseToJsonElement(text.substring(start, index)) }
        }
    }
    private fun string(): String {
        require(text.getOrNull(index) == '"'); val start = index++; var escaped = false
        while (index < text.length) {
            val c = text[index++]
            if (c == '"' && !escaped) return Json.parseToJsonElement(text.substring(start, index)).jsonPrimitive.content
            escaped = c == '\\' && !escaped
        }
        throw IllegalArgumentException()
    }
}

private fun readBounded(path: String): ByteArray = Files.newInputStream(Path.of(path)).use {
    it.readNBytes(MAX_BYTES + 1)
}

fun main(args: Array<String>) {
    val result = try {
        require(args.firstOrNull() == "validate" && args.size in setOf(3, 5))
        require(args[1] == "--rules" && (args.size == 3 || args[3] == "--contract"))
        validate(readBounded(args[2]), if (args.size == 5) readBounded(args[4]) else null)
    } catch (_: Exception) {
        Validation(2, buildJsonObject { put("status", "error"); put("code", "USAGE_OR_IO")
            put("summary", "用法：wpsky-actions validate --rules 文件 [--contract 游戏契约文件]；请检查 Java 环境和文件路径") })
    }
    // Machine-readable JSON stays UTF-8 even when Windows' default console charset is GBK.
    System.out.write((result.report.toString() + "\n").toByteArray(Charsets.UTF_8))
    System.out.flush()
    exitProcess(result.exitCode)
}
