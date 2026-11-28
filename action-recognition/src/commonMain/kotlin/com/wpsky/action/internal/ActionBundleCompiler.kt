package com.wpsky.action.internal

import kotlinx.serialization.json.*

/** Bounded, offline compiler. Stages fail closed before any executable plan is exposed. */
internal class ActionBundleCompiler(
    private val capabilities: Set<String> = setOf("pose-2d-v1", "fsm-v1", "axis1d-v1"),
) {
    fun compile(bytes: ByteArray): CompilationResult {
        val diagnostics = mutableListOf<RuleDiagnostic>()
        fun error(stage: Int, code: String, path: String) { diagnostics += RuleDiagnostic(stage, code, path) }
        if (bytes.size > 256 * 1024) return CompilationResult(null, listOf(RuleDiagnostic(0, "RESOURCE_LIMIT", "$")))
        val root = try {
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            normalizeIntegerFields(StrictRuleJson(text).read())
        } catch (e: RuleParseException) {
            return CompilationResult(null, listOf(RuleDiagnostic(0, e.code, e.location)))
        } catch (_: CharacterCodingException) {
            return CompilationResult(null, listOf(RuleDiagnostic(0, "INVALID_UTF8", "$")))
        }
        val schemaErrors = RuleSchema.validate(root)
        if (schemaErrors.isNotEmpty()) return CompilationResult(null, schemaErrors.map { RuleDiagnostic(1, "INVALID_SCHEMA", it) })
        val d = try { Json.decodeFromJsonElement<ActionBundleDefinition>(root) } catch (_: IllegalArgumentException) {
            return CompilationResult(null, listOf(RuleDiagnostic(1, "INVALID_SCHEMA", "$")))
        }
        fun unique(ids: List<String>, path: String, code: String = "DUPLICATE_ID") {
            if (ids.distinct().size != ids.size) error(2, code, path)
        }
        unique(d.features.map { it.id }, "features")
        unique(d.actions.map { it.id }, "actions")
        unique(d.scenes.map { it.id }, "scenes")
        unique(d.actions.map { it.outputId } + d.axes.map { it.id }, "outputs", "DUPLICATE_OUTPUT_ID")
        d.actions.forEach { unique(it.states.map { s -> s.id }, "actions.${it.id}.states") }
        if (diagnostics.isNotEmpty()) return CompilationResult(null, diagnostics)
        val features = d.features.associateBy { it.id }
        val ordered = mutableListOf<FeatureDefinition>()
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        fun visit(id: String) {
            if (id in visited) return
            val f = features[id] ?: run { error(3, "UNKNOWN_REFERENCE", "features.$id"); return }
            if (!visiting.add(id)) { error(3, "FEATURE_CYCLE", "features.$id"); return }
            f.references().forEach(::visit)
            visiting.remove(id); visited.add(id); ordered += f
        }
        d.features.forEach { visit(it.id) }
        fun conditionRefs(c: ConditionDefinition): List<String> = listOfNotNull(c.feature) + c.children().flatMap(::conditionRefs)
        d.actions.forEach { a ->
            val states = a.states.map { it.id }.toSet()
            (listOfNotNull(a.initialState, a.conflictResetState) + a.states.mapNotNull { it.onTimeout } +
                a.states.flatMap { it.transitions }.map { it.to }).forEach {
                if (it !in states) error(3, "UNKNOWN_REFERENCE", "actions.${a.id}.$it")
            }
            a.states.flatMap { it.transitions }.forEach { t ->
                if (t.emit != null && t.emit != a.outputId) error(3, "INVALID_EMIT", "actions.${a.id}")
                conditionRefs(t.condition).forEach { if (it !in features) error(3, "UNKNOWN_REFERENCE", "conditions.$it") }
            }
        }
        d.axes.forEach { if (it.feature !in features) error(3, "UNKNOWN_REFERENCE", "axes.${it.id}") }
        d.scenes.forEach { s ->
            s.actions.forEach { id -> if (d.actions.none { it.id == id }) error(3, "UNKNOWN_REFERENCE", "scenes.${s.id}.$id") }
            s.axes.forEach { id -> if (d.axes.none { it.id == id }) error(3, "UNKNOWN_REFERENCE", "scenes.${s.id}.$id") }
        }
        if (diagnostics.isNotEmpty()) return CompilationResult(null, diagnostics)
        val types = mutableMapOf<String, String>()
        val joints = mutableMapOf<String, Set<String>>()
        ordered.forEach { f ->
            fun type(ref: String?) = types[ref] ?: "invalid"
            fun check(ok: Boolean) { if (!ok) error(4, "TYPE_MISMATCH", "features.${f.id}") }
            val a = type(f.a); val b = type(f.b); val input = type(f.input)
            val result = when (f.op) {
                "joint", "midpoint" -> { if (f.op == "midpoint") check(a == "point" && b == "point"); "point" }
                "torso_scale" -> "image_length"
                "constant" -> f.unit
                "angle" -> { check(a == "point" && b == "point" && type(f.vertex) == "point"); "degree" }
                "relative_axis", "distance" -> {
                    check(type(f.scale) == "image_length")
                    check(if (f.op == "distance") a == "point" && b == "point" else type(f.point) == "point" && type(f.origin) == "point")
                    "dimensionless"
                }
                "add", "subtract" -> { check(a != "point" && a == b); a }
                "multiply" -> { check(a != "point" && b != "point" && (a == "dimensionless" || b == "dimensionless")); if (a == "dimensionless") b else a }
                "divide" -> { check(a != "point" && b != "point" && (b == "dimensionless" || a == b)); if (a == b) "dimensionless" else a }
                "image_axis" -> { check(type(f.point) == "point"); "dimensionless" }
                "velocity" -> {
                    check(input in listOf("dimensionless", "image_length", "degree"))
                    when (input) { "dimensionless" -> "per_second"; "image_length" -> "image_length_per_second"; else -> "degree_per_second" }
                }
                else -> {
                    check(input != "point")
                    if (f.op == "deadzone") check(input == "dimensionless")
                    if (f.op == "clamp" && f.min!! >= f.max!!) error(4, "INVALID_INTERVAL", "features.${f.id}")
                    input
                }
            }
            types[f.id] = result
            joints[f.id] = when (f.op) {
                "joint" -> setOf(f.joint!!)
                "torso_scale" -> TORSO_JOINTS
                else -> f.references().flatMap { joints.getValue(it) }.toSet()
            }
        }
        fun checkCondition(c: ConditionDefinition) {
            if (c.feature != null && types[c.feature] == "point") error(4, "TYPE_MISMATCH", "conditions.${c.feature}")
            if (c.op == "between" && c.min!! > c.max!!) error(4, "INVALID_INTERVAL", "conditions.${c.feature}")
            c.children().forEach(::checkCondition)
        }
        d.actions.flatMap { it.states }.flatMap { it.transitions }.forEach { checkCondition(it.condition) }
        d.axes.forEach { axis ->
            val f = features.getValue(axis.feature)
            if (types[f.id] != "dimensionless" || f.op != "clamp" || f.min != -1.0 || f.max != 1.0)
                error(4, "AXIS_MAPPING_REQUIRED", "axes.${axis.id}")
        }
        if (diagnostics.isNotEmpty()) return CompilationResult(null, diagnostics)
        d.actions.forEach { a ->
            val required = a.states.flatMap { it.transitions }.flatMap { conditionRefs(it.condition) }.flatMap { joints.getValue(it) }.toSet()
            if (!a.requiredJoints.containsAll(required)) error(5, "MISSING_REQUIRED_JOINT", "actions.${a.id}.requiredJoints")
            a.states.forEach { s ->
                if (s.timeoutMs != null && s.timeoutMs < s.minResidenceMs) error(5, "INVALID_STATE_TIMING", "actions.${a.id}.${s.id}")
                if (s.transitions.any { it.to == s.id && it.emit != null }) error(5, "EMITTING_SELF_LOOP", "actions.${a.id}.${s.id}")
            }
        }
        if (diagnostics.isNotEmpty()) return CompilationResult(null, diagnostics)
        val needed = buildSet {
            if (d.features.any { it.op in listOf("joint", "torso_scale") }) add("pose-2d-v1")
            if (d.actions.isNotEmpty()) add("fsm-v1")
            if (d.axes.isNotEmpty()) add("axis1d-v1")
        }
        if (!d.requiredCapabilities.containsAll(needed)) error(6, "MISSING_CAPABILITY", "requiredCapabilities")
        if (!capabilities.containsAll(d.requiredCapabilities)) error(6, "UNSUPPORTED_CAPABILITY", "requiredCapabilities")
        fun count(c: ConditionDefinition): Int = 1 + c.children().sumOf(::count)
        fun depth(c: ConditionDefinition): Int = 1 + (c.children().maxOfOrNull(::depth) ?: 0)
        d.actions.forEach { a ->
            val ts = a.states.flatMap { it.transitions }
            if (ts.size > 128 || ts.sumOf { count(it.condition) } > 2048 || ts.any { depth(it.condition) > 8 })
                error(6, "RESOURCE_LIMIT", "actions.${a.id}")
        }
        if (diagnostics.isNotEmpty()) return CompilationResult(null, diagnostics)
        d.actions.forEach { a ->
            fun warn(code: String) { diagnostics += RuleDiagnostic(7, code, "actions.${a.id}", true) }
            val reached = mutableSetOf(a.initialState)
            repeat(a.states.size) {
                a.states.filter { it.id in reached }.forEach { s -> reached.addAll(s.transitions.map { it.to }); s.onTimeout?.let(reached::add) }
            }
            if (reached.size < a.states.size) warn("UNREACHABLE_STATE")
            if (a.states.all { s -> s.transitions.none { it.emit != null } }) warn("NO_EVENT")
            val deps = a.states.flatMap { it.transitions }.flatMap { conditionRefs(it.condition) }.flatMap { joints.getValue(it) }.toSet()
            if (a.requiredJoints.any { it !in deps }) warn("EXTRA_REQUIRED_JOINT")
            // Conservative cycle warning: emission on any cycle requires sustained-pose replay.
            fun reaches(from: String, target: String, seen: MutableSet<String>): Boolean {
                if (from == target) return true
                if (!seen.add(from)) return false
                val s = a.states.first { it.id == from }
                return (s.transitions.map { it.to } + listOfNotNull(s.onTimeout)).any { reaches(it, target, seen) }
            }
            if (a.states.any { s -> s.transitions.any { it.emit != null && reaches(it.to, s.id, mutableSetOf()) } }) warn("EMISSION_CYCLE_REQUIRES_REPLAY")
            warn("DIRECTION_AND_RECOVERY_REPLAY_REQUIRED")
        }
        return CompilationResult(ActionExecutionPlan(d, ordered.toList(), joints.toMap()), diagnostics.toList())
    }
}

// JSON Schema integers are mathematical integers (120, 120.0 and 12e1 are equivalent).
private fun normalizeIntegerFields(value: JsonElement): JsonElement = when (value) {
    is JsonArray -> JsonArray(value.map(::normalizeIntegerFields))
    is JsonObject -> JsonObject(value.mapValues { (key, child) ->
        val n = (child as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        if (key in setOf("schemaVersion", "runtimeAbi", "featureAbi", "windowMs", "maxEvidenceGapMs", "priority",
                "minResidenceMs", "timeoutMs", "holdMs", "staleAfterMs") && n != null && n % 1.0 == 0.0 && n in -1e9..1e9)
            JsonPrimitive(n.toLong()) else normalizeIntegerFields(child)
    })
    else -> value
}

internal class RuleParseException(val code: String, val location: String) : Exception()

/** Checks duplicate decoded keys and depth before kotlinx.serialization constructs a tree. */
internal class StrictRuleJson(private val text: String, private val maxDepth: Int = 32) {
    private var at = 0
    private fun fail(code: String = "INVALID_JSON"): Nothing = throw RuleParseException(code, "byteOrChar:$at")
    private fun whitespace() { while (at < text.length && text[at] in " \r\n\t") at++ }
    private fun take(c: Char) { whitespace(); if (at >= text.length || text[at++] != c) fail() }
    private fun string(): String {
        whitespace(); val start = at; take('"')
        var escaped = false
        while (at < text.length) {
            val c = text[at++]
            if (!escaped && c == '"') return try { Json.decodeFromString<String>(text.substring(start, at)) } catch (_: IllegalArgumentException) { fail() }
            if (!escaped && c == '\\') escaped = true else escaped = false
        }
        fail()
    }
    private fun value(depth: Int) {
        if (depth > maxDepth) fail("RESOURCE_LIMIT")
        whitespace(); if (at >= text.length) fail()
        when (text[at]) {
            '{' -> {
                at++; whitespace(); val keys = mutableSetOf<String>()
                if (at < text.length && text[at] == '}') { at++; return }
                while (true) {
                    if (!keys.add(string())) fail("DUPLICATE_KEY")
                    take(':'); value(depth + 1); whitespace()
                    if (at < text.length && text[at] == '}') { at++; break }
                    take(',')
                }
            }
            '[' -> {
                at++; whitespace()
                if (at < text.length && text[at] == ']') { at++; return }
                while (true) { value(depth + 1); whitespace(); if (at < text.length && text[at] == ']') { at++; break }; take(',') }
            }
            '"' -> string()
            else -> {
                val start = at
                while (at < text.length && text[at] !in ",]} \r\n\t") at++
                val token = text.substring(start, at)
                if (token !in listOf("true", "false", "null")) {
                    if (!Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?").matches(token)) fail()
                    if (token.toDoubleOrNull()?.isFinite() != true) fail("NUMERIC_NONFINITE")
                }
            }
        }
    }
    fun read(): JsonElement {
        value(0); whitespace(); if (at != text.length) fail()
        return try { Json.parseToJsonElement(text) } catch (_: IllegalArgumentException) { fail() }
    }
}

/** Closed subset used by the frozen R1 schema; no remote refs or general schema execution. */
internal object RuleSchema {
    fun validate(value: JsonElement): List<String> = validateNode(value, schema, "$")
    private fun validateNode(v: JsonElement, s: JsonObject, path: String): List<String> {
        s["\$ref"]?.let { return validateNode(v, schema.getValue("\$defs").jsonObject.getValue("condition").jsonObject, path) }
        s["oneOf"]?.let { choices ->
            return if (choices.jsonArray.count { validateNode(v, it.jsonObject, path).isEmpty() } == 1) emptyList() else listOf(path)
        }
        val errors = mutableListOf<String>()
        fun check(ok: Boolean, p: String = path) { if (!ok) errors += p }
        s["const"]?.let { check(v == it) }
        s["enum"]?.let { check(v in it.jsonArray) }
        when (s["type"]?.jsonPrimitive?.content) {
            "object" -> {
                if (v !is JsonObject) return listOf(path)
                val properties = s["properties"]!!.jsonObject
                s["required"]?.jsonArray?.forEach { check(it.jsonPrimitive.content in v, "$path.${it.jsonPrimitive.content}") }
                v.forEach { (key, item) ->
                    val property = properties[key]
                    if (property == null) check(false, "$path.$key") else errors += validateNode(item, property.jsonObject, "$path.$key")
                }
                s["dependentRequired"]?.jsonObject?.forEach { (key, deps) ->
                    if (key in v) deps.jsonArray.forEach { check(it.jsonPrimitive.content in v, "$path.${it.jsonPrimitive.content}") }
                }
            }
            "array" -> {
                if (v !is JsonArray) return listOf(path)
                check(v.size >= (s["minItems"]?.jsonPrimitive?.int ?: 0) && v.size <= (s["maxItems"]?.jsonPrimitive?.int ?: Int.MAX_VALUE))
                if (s["uniqueItems"]?.jsonPrimitive?.boolean == true) check(v.distinct().size == v.size)
                v.forEachIndexed { i, e -> errors += validateNode(e, s["items"]!!.jsonObject, "$path[$i]") }
            }
            "string" -> {
                check(v is JsonPrimitive && v.isString)
                s["pattern"]?.let { check(v is JsonPrimitive && Regex(it.jsonPrimitive.content).matches(v.content)) }
            }
            "number", "integer" -> {
                val n = (v as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                if (n == null || !n.isFinite()) return listOf(path)
                if (s["type"]!!.jsonPrimitive.content == "integer") check(n % 1.0 == 0.0)
                s["minimum"]?.let { check(n >= it.jsonPrimitive.double) }
                s["maximum"]?.let { check(n <= it.jsonPrimitive.double) }
                s["exclusiveMaximum"]?.let { check(n < it.jsonPrimitive.double) }
            }
        }
        return errors
    }
    private val schema: JsonObject by lazy { Json.parseToJsonElement(SCHEMA_TEXT).jsonObject }
    private const val SCHEMA_TEXT = """{"${'$'}schema":"https://json-schema.org/draft/2020-12/schema","${'$'}defs":{"condition":{"oneOf":[{"type":"object","properties":{"feature":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"enum":["gt","gte","lt","lte"]},"value":{"type":"number"}},"required":["feature","op","value"],"additionalProperties":false},{"type":"object","properties":{"feature":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"between"},"min":{"type":"number"},"max":{"type":"number"}},"required":["feature","op","min","max"],"additionalProperties":false},{"type":"object","properties":{"all":{"type":"array","items":{"${'$'}ref":"#/${'$'}defs/condition"},"maxItems":16,"minItems":1}},"required":["all"],"additionalProperties":false},{"type":"object","properties":{"any":{"type":"array","items":{"${'$'}ref":"#/${'$'}defs/condition"},"maxItems":16,"minItems":1}},"required":["any"],"additionalProperties":false},{"type":"object","properties":{"not":{"${'$'}ref":"#/${'$'}defs/condition"}},"required":["not"],"additionalProperties":false}]}},"type":"object","properties":{"format":{"const":"wpsky.dynamic-actions"},"schemaVersion":{"const":1},"runtimeAbi":{"const":1},"featureAbi":{"const":1},"requiredCapabilities":{"type":"array","items":{"enum":["pose-2d-v1","fsm-v1","axis1d-v1"]},"uniqueItems":true,"minItems":1},"features":{"type":"array","items":{"oneOf":[{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"joint"},"joint":{"enum":["Nose","LeftShoulder","RightShoulder","LeftElbow","RightElbow","LeftWrist","RightWrist","LeftHip","RightHip","LeftKnee","RightKnee","LeftAnkle","RightAnkle"]}},"required":["id","op","joint"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"midpoint"},"a":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"b":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"}},"required":["id","op","a","b"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"torso_scale"}},"required":["id","op"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"relative_axis"},"point":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"origin":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"axis":{"enum":["right","up"]},"scale":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"}},"required":["id","op","point","origin","axis","scale"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"distance"},"a":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"b":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"scale":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"}},"required":["id","op","a","b","scale"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"angle"},"a":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"vertex":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"b":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"}},"required":["id","op","a","vertex","b"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"velocity"},"input":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"windowMs":{"type":"integer","minimum":20,"maximum":2000}},"required":["id","op","input","windowMs"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"displacement"},"input":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"windowMs":{"type":"integer","minimum":20,"maximum":2000}},"required":["id","op","input","windowMs"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"add"},"a":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"b":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"}},"required":["id","op","a","b"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"subtract"},"a":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"b":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"}},"required":["id","op","a","b"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"multiply"},"a":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"b":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"}},"required":["id","op","a","b"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"divide"},"a":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"b":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"}},"required":["id","op","a","b"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"constant"},"value":{"type":"number"},"unit":{"enum":["dimensionless","image_length","degree","per_second","image_length_per_second","degree_per_second"],"default":"dimensionless"}},"required":["id","op","value"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"clamp"},"input":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"min":{"type":"number"},"max":{"type":"number"}},"required":["id","op","input","min","max"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"deadzone"},"input":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"threshold":{"type":"number","minimum":0,"exclusiveMaximum":1}},"required":["id","op","input","threshold"],"additionalProperties":false},{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"op":{"const":"image_axis"},"point":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"axis":{"enum":["x","y"]}},"required":["id","op","point","axis"],"additionalProperties":false}]},"maxItems":256},"actions":{"type":"array","items":{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"outputId":{"type":"string","pattern":"^[0-9A-F]{8}${'$'}"},"initialState":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"maxEvidenceGapMs":{"type":"integer","minimum":1,"maximum":2000},"conflictGroup":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"priority":{"type":"integer","minimum":0,"maximum":1000},"conflictResetState":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"states":{"type":"array","items":{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"phase":{"enum":["Unknown","Candidate","Active","Cooldown"]},"minResidenceMs":{"type":"integer","minimum":0,"maximum":10000},"timeoutMs":{"type":"integer","minimum":1,"maximum":10000},"onTimeout":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"transitions":{"type":"array","items":{"type":"object","properties":{"to":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"when":{"${'$'}ref":"#/${'$'}defs/condition"},"holdMs":{"type":"integer","minimum":0,"maximum":10000},"emit":{"type":"string","pattern":"^[0-9A-F]{8}${'$'}"}},"required":["to","when","holdMs"],"additionalProperties":false},"maxItems":128}},"required":["id","phase","transitions"],"additionalProperties":false,"dependentRequired":{"timeoutMs":["onTimeout"],"onTimeout":["timeoutMs"]}},"maxItems":32,"minItems":1},"requiredJoints":{"type":"array","items":{"enum":["Nose","LeftShoulder","RightShoulder","LeftElbow","RightElbow","LeftWrist","RightWrist","LeftHip","RightHip","LeftKnee","RightKnee","LeftAnkle","RightAnkle"]},"minItems":1,"maxItems":13,"uniqueItems":true}},"required":["id","outputId","initialState","maxEvidenceGapMs","states","requiredJoints"],"additionalProperties":false,"dependentRequired":{"conflictGroup":["priority","conflictResetState"],"priority":["conflictGroup"],"conflictResetState":["conflictGroup"]}},"maxItems":16},"axes":{"type":"array","items":{"type":"object","properties":{"id":{"type":"string","pattern":"^[0-9A-F]{8}${'$'}"},"feature":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"staleAfterMs":{"type":"integer","minimum":100,"maximum":500}},"required":["id","feature","staleAfterMs"],"additionalProperties":false},"maxItems":8},"scenes":{"type":"array","items":{"type":"object","properties":{"id":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"actions":{"type":"array","items":{"type":"string","pattern":"^[a-z][a-z0-9_]{0,63}${'$'}"},"maxItems":16,"uniqueItems":true},"axes":{"type":"array","items":{"type":"string","pattern":"^[0-9A-F]{8}${'$'}"},"maxItems":8,"uniqueItems":true}},"required":["id","actions","axes"],"additionalProperties":false},"maxItems":32,"minItems":1}},"required":["format","schemaVersion","runtimeAbi","featureAbi","requiredCapabilities","features","actions","axes","scenes"],"additionalProperties":false,"description":"首版规则语义见 rules-semantics-v1.md；结构通过后必须执行语义检查。尚未发布的 v1 草案细化，不兼容旧草案不构成生产 ABI 升级。"}"""
}
