package com.wpsky.action.internal

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import kotlin.test.*

internal fun exampleDefinition(): ActionBundleDefinition = Json.decodeFromString(DynamicRuleFixtures.example)
internal fun compileDefinition(d: ActionBundleDefinition): ActionExecutionPlan {
    val r = ActionBundleCompiler().compile(Json.encodeToString(d).encodeToByteArray())
    return assertNotNull(r.plan, r.diagnostics.toString())
}

class ActionBundleCompilerTest {
    @Test fun frozenRuleStructureCases() {
        val cases = Json.parseToJsonElement(DynamicRuleFixtures.structure).jsonArray.filter { it.jsonObject["schema"]!!.jsonPrimitive.content == "rules" }
        assertEquals(7, cases.size)
        cases.forEach { entry ->
            val c = entry.jsonObject
            val result = ActionBundleCompiler().compile(c.getValue("payload").toString().encodeToByteArray())
            assertEquals(c.getValue("valid").jsonPrimitive.boolean, result.plan != null, c["name"].toString() + result.diagnostics)
        }
    }
    @Test fun allThirteenSemanticCasesExecuteCompiler() {
        val cases = Json.parseToJsonElement(DynamicRuleFixtures.semantic).jsonArray
        assertEquals(13, cases.size)
        cases.forEach { entry ->
            val c = entry.jsonObject
            val result = ActionBundleCompiler().compile(c.getValue("rules").toString().encodeToByteArray())
            val expected = c.getValue("expected").jsonObject
            if (expected["result"]?.jsonPrimitive?.content == "ACCEPT") assertNotNull(result.plan)
            else {
                assertNull(result.plan)
                assertTrue(result.diagnostics.any { it.code == expected["error"]!!.jsonPrimitive.content }, c["id"].toString() + result.diagnostics)
            }
        }
    }
    @Test fun parserRejectsDuplicateEscapedKeysUtf8DepthAndNonfinite() {
        fun code(text: String) = ActionBundleCompiler().compile(text.encodeToByteArray()).diagnostics.first().code
        assertEquals("DUPLICATE_KEY", code("{\"a\":1,\"\\u0061\":2}"))
        assertEquals("NUMERIC_NONFINITE", code("{\"a\":1e999}"))
        assertEquals("RESOURCE_LIMIT", code("[".repeat(40) + "0" + "]".repeat(40)))
        assertEquals("INVALID_UTF8", ActionBundleCompiler().compile(byteArrayOf(0xc3.toByte(), 0x28)).diagnostics.first().code)
        assertEquals("RESOURCE_LIMIT", ActionBundleCompiler().compile(ByteArray(256 * 1024 + 1)).diagnostics.first().code)
    }
    @Test fun futureAbiUnknownFieldsAndUnsupportedCapabilitiesFailClosed() {
        val d = exampleDefinition()
        assertNull(ActionBundleCompiler().compile(Json.encodeToString(d.copy(runtimeAbi = 2)).encodeToByteArray()).plan)
        assertNull(ActionBundleCompiler().compile(DynamicRuleFixtures.example.replace("\"format\":", "\"unexpected\":0,\"format\":").encodeToByteArray()).plan)
        assertEquals("UNSUPPORTED_CAPABILITY", ActionBundleCompiler(emptySet()).compile(DynamicRuleFixtures.example.encodeToByteArray()).diagnostics.first().code)
        assertNotNull(ActionBundleCompiler().compile(DynamicRuleFixtures.example.replace("\"holdMs\":120", "\"holdMs\":12e1").encodeToByteArray()).plan)
    }
    @Test fun aggregateTransitionsAndConditionDepthAreBounded() {
        val d = exampleDefinition(); val a = d.actions.single(); val s = a.states.first()
        val many = a.copy(states = listOf(s.copy(transitions = List(128) { s.transitions.first() })) + a.states.drop(1))
        assertTrue(ActionBundleCompiler().compile(Json.encodeToString(d.copy(actions = listOf(many))).encodeToByteArray()).diagnostics.any { it.code == "RESOURCE_LIMIT" })
        var c = s.transitions.first().condition
        repeat(8) { c = ConditionDefinition(not = c) }
        val deep = a.copy(states = listOf(s.copy(transitions = listOf(s.transitions.first().copy(condition = c)))) + a.states.drop(1))
        assertTrue(ActionBundleCompiler().compile(Json.encodeToString(d.copy(actions = listOf(deep))).encodeToByteArray()).diagnostics.any { it.code == "RESOURCE_LIMIT" })
    }
}
