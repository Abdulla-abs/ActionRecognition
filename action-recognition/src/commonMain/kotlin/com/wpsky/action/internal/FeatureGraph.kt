package com.wpsky.action.internal

import kotlin.math.*

internal sealed interface FeatureValue {
    data class Scalar(val value: Double) : FeatureValue
    data class Point2(val x: Double, val y: Double) : FeatureValue
    data object Unknown : FeatureValue
    data object Warmup : FeatureValue
}

/** Explicit image-space boundary. The caller supplies corrected, unmirrored pixel coordinates. */
internal data class DynamicJoint(val x: Double, val y: Double, val confidence: Double?, val observed: Boolean = true) {
    internal fun point(): FeatureValue.Point2? = if (observed && x.isFinite() && y.isFinite() &&
        confidence != null && confidence.isFinite() && confidence in 0.30..1.0) FeatureValue.Point2(x, y) else null
}

internal class RuntimeBudgetException : Exception()

/** One graph per player/source instance; resetting an action never resets these windows. */
internal class FeatureGraph internal constructor(private val nodes: List<FeatureDefinition>) {
    internal constructor(plan: ActionExecutionPlan) : this(plan.orderedFeatures)
    private data class Sample(val time: Long, val value: FeatureValue)
    private val windows = nodes.filter { it.windowMs != null }.groupBy { it.input!! }
        .mapValues { (_, ns) -> ns.maxOf { it.windowMs!! }.toLong() * NS_PER_MS }
    private val history = mutableMapOf<String, MutableList<Sample>>()
    var diagnostics: List<String> = emptyList(); private set
    fun reset() { history.clear(); diagnostics = emptyList() }

    fun evaluate(timeNs: Long, joints: Map<String, DynamicJoint>, imageWidth: Int = 0,
                 imageHeight: Int = 0): Map<String, FeatureValue> {
        val values = mutableMapOf<String, FeatureValue>()
        val faults = mutableListOf<String>()
        fun finite(value: FeatureValue): FeatureValue {
            val ok = when (value) {
                is FeatureValue.Scalar -> value.value.isFinite()
                is FeatureValue.Point2 -> value.x.isFinite() && value.y.isFinite()
                else -> true
            }
            if (!ok) faults += "NUMERIC_NONFINITE"
            return if (ok) value else FeatureValue.Unknown
        }
        nodes.forEach { f ->
            fun point(ref: String?) = values[ref] as? FeatureValue.Point2
            fun scalar(ref: String?) = (values[ref] as? FeatureValue.Scalar)?.value
            fun number(n: Double?) = n?.let { FeatureValue.Scalar(it) } ?: FeatureValue.Unknown
            val a = point(f.a); val b = point(f.b)
            val x = scalar(f.a); val y = scalar(f.b); val input = scalar(f.input)
            val value: FeatureValue = when (f.op) {
                "joint" -> joints[f.joint]?.point() ?: FeatureValue.Unknown
                "constant" -> FeatureValue.Scalar(f.value!!)
                "midpoint" -> if (a != null && b != null) FeatureValue.Point2((a.x + b.x) * 0.5, (a.y + b.y) * 0.5) else FeatureValue.Unknown
                "torso_scale" -> {
                    val ps = TORSO_JOINTS.map { joints[it]?.point() }
                    if (ps.any { it == null }) FeatureValue.Unknown else {
                        val p = ps.filterNotNull()
                        val sx = (p[0].x + p[1].x) * 0.5; val sy = (p[0].y + p[1].y) * 0.5
                        val hx = (p[2].x + p[3].x) * 0.5; val hy = (p[2].y + p[3].y) * 0.5
                        if (listOf(sx, sy, hx, hy).any { !it.isFinite() }) number(Double.NaN)
                        else number(hypot(sx - hx, sy - hy).takeIf { it > 1e-3 })
                    }
                }
                "relative_axis", "distance" -> {
                    val p = if (f.op == "distance") a else point(f.point)
                    val o = if (f.op == "distance") b else point(f.origin)
                    val scale = scalar(f.scale)
                    if (p == null || o == null || scale == null || scale <= 1e-3) FeatureValue.Unknown else number(
                        (if (f.op == "distance") hypot(p.x - o.x, p.y - o.y) else if (f.axis == "up") o.y - p.y else p.x - o.x) / scale)
                }
                "image_axis" -> {
                    val p = point(f.point)
                    val horizontal = f.axis == "x"
                    val extent = if (horizontal) imageWidth else imageHeight
                    if (p == null || extent <= 0) FeatureValue.Unknown
                    else number(2.0 * (if (horizontal) p.x else p.y) / extent - 1.0)
                }
                "angle" -> {
                    val v = point(f.vertex)
                    if (a == null || b == null || v == null) FeatureValue.Unknown else {
                        val ax = a.x - v.x; val ay = a.y - v.y; val bx = b.x - v.x; val by = b.y - v.y
                        val na = hypot(ax, ay); val nb = hypot(bx, by)
                        val dot = ax * bx + ay * by; val norm = na * nb
                        if (listOf(ax, ay, bx, by, na, nb, dot, norm).any { !it.isFinite() }) number(Double.NaN)
                        else if (na < 1e-6 || nb < 1e-6) FeatureValue.Unknown else
                            number(acos((dot / norm).coerceIn(-1.0, 1.0)) * 180.0 / PI)
                    }
                }
                "velocity", "displacement" -> window(f, timeNs)
                "clamp" -> number(input?.coerceIn(f.min!!, f.max!!))
                "deadzone" -> number(input?.let { if (abs(it) <= f.threshold!!) 0.0 else it })
                else -> if (x == null || y == null) FeatureValue.Unknown else number(when (f.op) {
                    "add" -> x + y; "subtract" -> x - y; "multiply" -> x * y
                    "divide" -> if (abs(y) < 1e-6) null else x / y
                    else -> throw RuntimeBudgetException()
                })
            }
            val result = finite(value)
            values[f.id] = result
            windows[f.id]?.let { span ->
                val samples = history.getOrPut(f.id) { mutableListOf() }
                samples += Sample(timeNs, result)
                val boundary = timeNs - span
                while (samples.size > 1 && samples[1].time <= boundary) samples.removeAt(0)
                if (samples.size > 512) throw RuntimeBudgetException()
            }
        }
        diagnostics = faults.toList()
        return values.toMap()
    }

    private fun window(f: FeatureDefinition, time: Long): FeatureValue {
        val samples = history[f.input] ?: return FeatureValue.Warmup
        val boundary = time - f.windowMs!!.toLong() * NS_PER_MS
        val before = samples.indexOfLast { it.time <= boundary }
        if (before < 0) return FeatureValue.Warmup
        val slice = samples.subList(before, samples.size)
        if (slice.any { it.value !is FeatureValue.Scalar } || slice.zipWithNext().any { (a, b) -> b.time - a.time > 100 * NS_PER_MS })
            return FeatureValue.Unknown
        val first = slice.first()
        val start = (first.value as FeatureValue.Scalar).value
        val baseline = if (first.time == boundary) start else {
            val next = slice.getOrNull(1) ?: return FeatureValue.Warmup
            start + ((next.value as FeatureValue.Scalar).value - start) * (boundary - first.time).toDouble() / (next.time - first.time)
        }
        val delta = (slice.last().value as FeatureValue.Scalar).value - baseline
        return FeatureValue.Scalar(if (f.op == "velocity") delta / (f.windowMs / 1000.0) else delta)
    }
}

internal enum class Truth { True, False, Unknown }
internal fun ConditionDefinition.evaluate(values: Map<String, FeatureValue>): Truth {
    fun truth(b: Boolean) = if (b) Truth.True else Truth.False
    all?.let { cs -> val rs = cs.map { it.evaluate(values) }; return if (Truth.False in rs) Truth.False else if (Truth.Unknown in rs) Truth.Unknown else Truth.True }
    any?.let { cs -> val rs = cs.map { it.evaluate(values) }; return if (Truth.True in rs) Truth.True else if (Truth.Unknown in rs) Truth.Unknown else Truth.False }
    not?.let { return when (it.evaluate(values)) { Truth.True -> Truth.False; Truth.False -> Truth.True; Truth.Unknown -> Truth.Unknown } }
    val n = (values[feature] as? FeatureValue.Scalar)?.value?.takeIf { it.isFinite() } ?: return Truth.Unknown
    return truth(when (op) { "gt" -> n > value!!; "gte" -> n >= value!!; "lt" -> n < value!!; "lte" -> n <= value!!; "between" -> n >= min!! && n <= max!!; else -> false })
}
