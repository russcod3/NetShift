package edu.cs312.netshift.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import org.json.JSONArray
import org.json.JSONObject

/** Native playback of the exact CSS keyframe values exported from Figma's Riff 23 timeline. */
internal class BurstTrack(
    private val times: FloatArray,
    private val values: FloatArray,
    private val easings: Array<Easing>,
) {
    fun at(timeMs: Float): Float {
        if (timeMs <= times.first()) return values.first()
        if (timeMs >= times.last()) return values.last()
        var low = 0
        var high = times.lastIndex
        while (high - low > 1) {
            val middle = (low + high) / 2
            if (times[middle] <= timeMs) low = middle else high = middle
        }
        val fraction = (timeMs - times[low]) / (times[high] - times[low])
        return values[low] + (values[high] - values[low]) * easings[low].transform(fraction)
    }

    companion object {
        fun fromJson(frames: JSONArray): BurstTrack {
            val times = FloatArray(frames.length())
            val values = FloatArray(frames.length())
            val easings = Array<Easing>(frames.length()) { LinearEasing }
            for (index in 0 until frames.length()) {
                val frame = frames.getJSONObject(index)
                times[index] = frame.getDouble("t").toFloat()
                values[index] = frame.getDouble("v").toFloat()
                val curve = frame.optJSONArray("e")
                easings[index] = when {
                    curve != null -> CubicBezierEasing(curve.getDouble(0).toFloat(), curve.getDouble(1).toFloat(),
                        curve.getDouble(2).toFloat(), curve.getDouble(3).toFloat())
                    frame.optString("e") == "hold" -> Easing { 0f }
                    else -> LinearEasing
                }
            }
            require(times.isNotEmpty() && (1 until times.size).all { times[it] > times[it - 1] })
            return BurstTrack(times, values, easings)
        }
    }
}

internal data class BurstNode(
    val id: String,
    val name: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val asset: String?,
    val color: String?,
    val padded: Boolean,
    val parent: String?,
    val tracks: Map<String, BurstTrack>,
) {
    fun value(field: String, timeMs: Float, fallback: Float) = tracks[field]?.at(timeMs) ?: fallback
    val isSuccess: Boolean get() = name == "Disc" || name == "Disc shine" || name == "Check" || name == "Ring progress"
    val isParticle: Boolean get() = name.startsWith("Confetti ")
}

internal data class BurstScene(
    val durationMs: Int,
    val playFromMs: Float,
    val holdSuccessAtMs: Float,
    val width: Float,
    val centerX: Float,
    val centerY: Float,
    val nodes: List<BurstNode>,
) {
    fun timeFor(node: BurstNode, timeMs: Float): Float =
        if (node.isSuccess) timeMs.coerceAtMost(holdSuccessAtMs) else timeMs

    companion object {
        fun fromJson(text: String): BurstScene {
            val root = JSONObject(text)
            val values = root.getJSONArray("nodes")
            val nodes = (0 until values.length()).map { index ->
                val item = values.getJSONObject(index)
                val tracks = item.getJSONObject("tracks")
                BurstNode(item.getString("id"), item.getString("name"), item.getDouble("x").toFloat(),
                    item.getDouble("y").toFloat(), item.getDouble("w").toFloat(), item.getDouble("h").toFloat(),
                    item.optString("asset").takeIf { it.isNotEmpty() }, item.optString("color").takeIf { it.isNotEmpty() },
                    item.optBoolean("padded"), item.optString("parent").takeIf { it.isNotEmpty() },
                    tracks.keys().asSequence().associateWith { BurstTrack.fromJson(tracks.getJSONArray(it)) })
            }
            val center = root.getJSONArray("center")
            return BurstScene(root.getJSONObject("source").getInt("durationMs"), root.getDouble("playFromMs").toFloat(),
                root.getDouble("holdSuccessAtMs").toFloat(), root.getDouble("width").toFloat(),
                center.getDouble(0).toFloat(), center.getDouble(1).toFloat(), nodes)
        }
    }
}
