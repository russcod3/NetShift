package edu.cs312.netshift.ui.components

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.core.graphics.PathParser
import edu.cs312.netshift.R
import edu.cs312.netshift.ui.theme.LocalUiMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import org.json.JSONObject

/** One completion burst per dialog, cropped around the original scene's center at a uniform scale. */
@Composable
internal fun CompletionBurst(modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val motion = LocalUiMotion.current
    val artwork by produceState(BurstArtworkCache.current, context) {
        value = BurstArtworkCache.request(context).await()
    }
    val timeline = remember { Animatable(0f) }
    LaunchedEffect(artwork, motion) {
        val scene = artwork?.scene ?: return@LaunchedEffect
        timeline.snapTo(if (motion) scene.playFromMs else scene.holdSuccessAtMs)
        if (motion) timeline.animateTo(scene.durationMs.toFloat(),
            tween((scene.durationMs - scene.playFromMs).toInt(), easing = LinearEasing))
    }
    Box(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
        val vertical = Brush.verticalGradient(0f to Color.Transparent, .16f to Color.Black,
            .84f to Color.Black, 1f to Color.Transparent)
        val horizontal = Brush.horizontalGradient(0f to Color.Transparent, .08f to Color.Black,
            .92f to Color.Black, 1f to Color.Transparent)
        onDrawWithContent {
            drawContent()
            drawRect(vertical, blendMode = BlendMode.DstIn)
            drawRect(horizontal, blendMode = BlendMode.DstIn)
        }
    }.then(if (artwork != null) Modifier.testTag("completion-celebration") else Modifier)) {
        Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
            val loaded = artwork ?: return@Canvas
            val sceneScale = minOf(size.width / loaded.scene.width, size.height / 600f)
            clipRect {
                withTransform({
                    translate(size.width / 2f, size.height / 2f)
                    scale(sceneScale, sceneScale, Offset.Zero)
                    translate(-loaded.scene.centerX, -loaded.scene.centerY)
                }) { loaded.draw(this, if (motion) timeline.value else loaded.scene.holdSuccessAtMs, !motion) }
            }
        }
    }
}

/** Begin decoding during the network test rather than on the completion frame. */
internal suspend fun preloadCompletionBurst(context: Context) {
    BurstArtworkCache.request(context.applicationContext).await()
}

private object BurstArtworkCache {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var task: Deferred<BurstArtwork>? = null
    @Volatile var current: BurstArtwork? = null
        private set

    fun request(context: Context): Deferred<BurstArtwork> = synchronized(this) {
        task ?: scope.async { BurstArtwork.load(context).also { current = it } }.also { task = it }
    }
}

private class BurstMask(path: String, strokeWidth: Float) {
    private val measure = PathMeasure(requireNotNull(PathParser.createPathFromPathData(path)), false)
    private val segment = Path()
    private val outline = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        this.strokeWidth = strokeWidth
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    fun at(fraction: Float): androidx.compose.ui.graphics.Path {
        segment.reset()
        outline.reset()
        measure.getSegment(0f, measure.length * fraction.coerceIn(0f, 1f), segment, true)
        paint.getFillPath(segment, outline)
        return outline.asComposePath()
    }
}

private data class BurstSprite(val image: ImageBitmap, val width: Float, val height: Float, val mask: BurstMask?)

private class BurstArtwork(val scene: BurstScene, private val sprites: Map<String, BurstSprite>) {
    private val nodesById = scene.nodes.associateBy { it.id }
    private val colors = scene.nodes.filter { it.color != null }.associate { it.id to Color(android.graphics.Color.parseColor(it.color)) }

    fun draw(scope: DrawScope, timeMs: Float, reducedMotion: Boolean) = with(scope) {
        for (node in scene.nodes) {
            if (node.name == "Head") continue // This frame supplies its child's rotation pivot.
            if (reducedMotion && (node.isParticle || node.name.startsWith("Shock") || node.name == "Flash" || node.name == "Head dot")) continue
            val time = scene.timeFor(node, timeMs)
            val alpha = node.value("alpha", time, 1f).coerceIn(0f, 1f)
            if (alpha <= 0f) continue
            val parent = node.parent?.let(nodesById::get)
            withTransform({
                if (parent != null) rotate(Math.toDegrees(parent.value("rotation", timeMs, 0f).toDouble()).toFloat(),
                    Offset(parent.x + parent.width / 2f, parent.y + parent.height / 2f))
                translate(node.x + node.width / 2f + node.value("x", time, 0f),
                    node.y + node.height / 2f + node.value("y", time, 0f))
                rotate(Math.toDegrees(node.value("rotation", time, 0f).toDouble()).toFloat(), Offset.Zero)
                val uniform = node.value("scale", time, 1f)
                scale(uniform, uniform * node.value("scaleY", time, 1f), Offset.Zero)
                translate(-node.width / 2f, -node.height / 2f)
            }) {
                val sprite = node.asset?.let(sprites::get)
                if (sprite != null) {
                    val width = if (node.padded) sprite.width else node.width
                    val height = if (node.padded) sprite.height else node.height
                    withTransform({
                        translate((node.width - width) / 2f, (node.height - height) / 2f)
                        scale(width / sprite.width, height / sprite.height, Offset.Zero)
                    }) {
                        fun DrawScope.drawSprite() = withTransform({
                            scale(sprite.width / sprite.image.width, sprite.height / sprite.image.height, Offset.Zero)
                        }) { drawImage(sprite.image, alpha = alpha) }
                        if (sprite.mask != null) clipPath(sprite.mask.at(node.value("trim", time, 1f))) { drawSprite() }
                        else drawSprite()
                    }
                } else {
                    drawRoundRect(colors.getValue(node.id), size = Size(node.width, node.height),
                        cornerRadius = CornerRadius(4f, 4f), alpha = alpha)
                }
            }
        }
    }

    companion object {
        fun load(context: Context): BurstArtwork {
            fun text(resource: Int) = context.resources.openRawResource(resource).bufferedReader().use { it.readText() }
            val scene = BurstScene.fromJson(text(R.raw.completion_burst))
            val values = JSONObject(text(R.raw.completion_burst_sprites))
            val sprites = values.keys().asSequence().associateWith { name ->
                val data = values.getJSONObject(name)
                val mask = data.optJSONObject("mask")?.let { BurstMask(it.getString("path"), it.getDouble("strokeWidth").toFloat()) }
                BurstSprite(requireNotNull(BitmapFactory.decodeResource(context.resources, CompletionBurstSprites.resources.getValue(name))).asImageBitmap(),
                    data.getDouble("width").toFloat(), data.getDouble("height").toFloat(), mask)
            }
            return BurstArtwork(scene, sprites)
        }
    }
}
