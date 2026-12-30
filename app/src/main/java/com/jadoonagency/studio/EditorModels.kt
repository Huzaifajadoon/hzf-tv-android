package com.jadoonagency.studio

import android.net.Uri
import java.util.UUID
import kotlin.math.pow

enum class ClipKind { VIDEO, AUDIO, IMAGE, TEXT, SHAPE }

data class EasingPreset(val id: String, val label: String, val curve: List<Float>)

val EASING_PRESETS = listOf(
    EasingPreset("linear", "Linear", listOf(0f, 0f, 1f, 1f)),
    EasingPreset("ease", "Ease", listOf(0.25f, 0.1f, 0.25f, 1f)),
    EasingPreset("ease-in", "Ease In", listOf(0.42f, 0f, 1f, 1f)),
    EasingPreset("ease-out", "Ease Out", listOf(0f, 0f, 0.58f, 1f)),
    EasingPreset("ease-in-out", "Ease In-Out", listOf(0.42f, 0f, 0.58f, 1f)),
    EasingPreset("smooth", "Smooth", listOf(0.22f, 1f, 0.36f, 1f)),
    EasingPreset("snappy", "Snappy", listOf(0.16f, 1f, 0.3f, 1f)),
    EasingPreset("overshoot", "Overshoot", listOf(0.34f, 1.56f, 0.64f, 1f)),
    EasingPreset("spring", "Spring", listOf(0.175f, 0.885f, 0.32f, 1.275f))
)

data class Keyframe(
    val timeSec: Float,
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val opacity: Float = 1f
)

data class InterpolatedTransform(
    val x: Float,
    val y: Float,
    val scale: Float,
    val rotation: Float,
    val opacity: Float
)

data class EditorClip(
    val id: String = UUID.randomUUID().toString(),
    val trackId: String,
    val kind: ClipKind,
    val name: String,
    val uri: Uri? = null,
    val startMs: Long = 0L,
    val durationMs: Long = 4000L,
    val sourceOffsetMs: Long = 0L,
    val speed: Float = 1.0f,          // Independent per-clip slow-mo / speed (0.25x–4.0x)
    val volume: Float = 1.0f,         // 0.0–2.0
    val muted: Boolean = false,
    val text: String = "",
    val textColorHex: String = "#FFFFFF",
    val fontSizeSp: Float = 26f,
    val glow: Float = 0f,
    val blendMode: String = "normal", // normal, screen, multiply, overlay, darken, lighten
    val mask: String = "none",        // none, circle, roundrect, diamond
    val cropT: Float = 0f,
    val cropB: Float = 0f,
    val cropL: Float = 0f,
    val cropR: Float = 0f,
    val lut: String = "None",         // None, Cinema, Noir, Moody, Vivid, Warm, Cool
    val brightness: Float = 1.0f,     // 0.2–2.0
    val contrast: Float = 1.0f,       // 0.2–2.0
    val saturation: Float = 1.0f,     // 0.0–2.5
    val scale: Float = 1.0f,          // 0.1–3.0
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val rotation: Float = 0f,
    val opacity: Float = 1.0f,        // 0.0–1.0
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val easingId: String = "ease-in-out",
    val kfCurve: List<Float> = listOf(0.42f, 0f, 0.58f, 1f),
    val kfs: List<Keyframe> = emptyList() // ZERO auto-keyframes on import!
)

data class EditorTrack(
    val id: String,
    val name: String,
    val isAudio: Boolean = false,
    val visible: Boolean = true,
    val locked: Boolean = false
)

data class ProjectSnapshot(
    val tracks: List<EditorTrack>,
    val clips: List<EditorClip>,
    val selectedClipId: String?,
    val playheadMs: Long
)

fun defaultTracks(): List<EditorTrack> = listOf(
    EditorTrack(id = "L1", name = "Layer 1", isAudio = false),
    EditorTrack(id = "S1", name = "Sound 1", isAudio = true)
)

/** Evaluates cubic-bezier smoothness easing on [0..1]. */
fun evalCubicBezier(tIn: Float, curve: List<Float>): Float {
    val t = tIn.coerceIn(0f, 1f)
    if (curve.size < 4) return t
    val p1x = curve[0]; val p1y = curve[1]; val p2x = curve[2]; val p2y = curve[3]
    var u = t
    for (i in 0 until 6) {
        val inv = 1f - u
        val bx = 3f * inv * inv * u * p1x + 3f * inv * u * u * p2x + u.pow(3)
        val dx = 3f * inv * inv * p1x + 6f * inv * u * (p2x - p1x) + 3f * u * u * (1f - p2x)
        if (kotlin.math.abs(dx) < 1e-4f) break
        u = (u - (bx - t) / dx).coerceIn(0f, 1f)
    }
    val inv = 1f - u
    return (3f * inv * inv * u * p1y + 3f * inv * u * u * p2y + u.pow(3))
}

/** Real smoothed keyframe interpolation for live preview. */
fun interpolateClipTransform(clip: EditorClip, localSec: Float): InterpolatedTransform {
    if (clip.kfs.size < 2) {
        return InterpolatedTransform(clip.offsetX, clip.offsetY, clip.scale, clip.rotation, clip.opacity)
    }
    val sorted = clip.kfs.sortedBy { it.timeSec }
    if (localSec <= sorted.first().timeSec) {
        val k = sorted.first()
        return InterpolatedTransform(k.x, k.y, k.scale, k.rotation, k.opacity)
    }
    if (localSec >= sorted.last().timeSec) {
        val k = sorted.last()
        return InterpolatedTransform(k.x, k.y, k.scale, k.rotation, k.opacity)
    }
    val i = sorted.indexOfLast { it.timeSec <= localSec }.coerceIn(0, sorted.size - 2)
    val a = sorted[i]
    val b = sorted[i + 1]
    val span = (b.timeSec - a.timeSec).coerceAtLeast(0.001f)
    val e = evalCubicBezier((localSec - a.timeSec) / span, clip.kfCurve)
    return InterpolatedTransform(
        x = a.x + (b.x - a.x) * e,
        y = a.y + (b.y - a.y) * e,
        scale = a.scale + (b.scale - a.scale) * e,
        rotation = a.rotation + (b.rotation - a.rotation) * e,
        opacity = (a.opacity + (b.opacity - a.opacity) * e).coerceIn(0f, 1f)
    )
}
