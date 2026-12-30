package com.jadoonagency.studio

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Contrast
import androidx.media3.effect.Crop
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.TextOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import java.io.File

@OptIn(UnstableApi::class)
class ExportManager(private val context: Context) {

    private var activeTransformer: Transformer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var progressRunnable: Runnable? = null

    fun exportTimelineMp4(
        clips: List<EditorClip>,
        onProgress: (Int) -> Unit,
        onComplete: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        val videoClips = clips.filter { it.kind == ClipKind.VIDEO && it.uri != null }.sortedBy { it.startMs }
        val audioClips = clips.filter { it.kind == ClipKind.AUDIO && it.uri != null && !it.muted }.sortedBy { it.startMs }
        val textClips = clips.filter { it.kind == ClipKind.TEXT && it.text.isNotBlank() }

        if (videoClips.isEmpty()) {
            onError("Import at least one video clip first.")
            return
        }

        val outFile = File(context.cacheDir, "jadoon_export_${System.currentTimeMillis()}.mp4")
        val editedVideoItems = videoClips.map { clip ->
            val spd = clip.speed.coerceIn(0.25f, 4.0f)
            val mediaItem = MediaItem.Builder()
                .setUri(clip.uri!!)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.sourceOffsetMs.coerceAtLeast(0L))
                        .setEndPositionMs((clip.sourceOffsetMs + (clip.durationMs * spd).toLong()).coerceAtLeast(100L))
                        .build()
                )
                .build()

            val videoEffects = mutableListOf<Effect>()
            val audioProcessors = mutableListOf<AudioProcessor>()

            // Real per-clip slow-motion / speed (video + pitch-preserved audio)
            if (spd != 1.0f) {
                videoEffects.add(SpeedChangeEffect(spd))
                audioProcessors.add(SonicAudioProcessor().apply { setSpeed(spd) })
            }

            // Real Crop (NDC coordinates -1..1)
            if (clip.cropT > 0f || clip.cropB > 0f || clip.cropL > 0f || clip.cropR > 0f) {
                val left = (-1f + (clip.cropL / 50f)).coerceIn(-1f, 0.8f)
                val right = (1f - (clip.cropR / 50f)).coerceIn(left + 0.1f, 1f)
                val top = (1f - (clip.cropT / 50f)).coerceIn(-0.8f, 1f)
                val bottom = (-1f + (clip.cropB / 50f)).coerceIn(-1f, top - 0.1f)
                videoEffects.add(Crop(left, right, bottom, top))
            }

            // LUT / Color presets
            when (clip.lut.lowercase()) {
                "noir" -> videoEffects.add(RgbFilter.createGrayscaleFilter())
                "cinema" -> {
                    videoEffects.add(Contrast(0.18f))
                    videoEffects.add(HslAdjustment.Builder().adjustSaturation(-10f).build())
                }
                "moody" -> {
                    videoEffects.add(Contrast(0.24f))
                    videoEffects.add(HslAdjustment.Builder().adjustSaturation(-26f).build())
                }
                "vivid" -> videoEffects.add(HslAdjustment.Builder().adjustSaturation(38f).build())
                "warm" -> videoEffects.add(HslAdjustment.Builder().adjustHue(-8f).adjustSaturation(14f).build())
                "cool" -> videoEffects.add(HslAdjustment.Builder().adjustHue(12f).adjustSaturation(-8f).build())
            }

            if (clip.contrast != 1.0f) {
                videoEffects.add(Contrast((clip.contrast - 1.0f).coerceIn(-1f, 1f)))
            }
            if (clip.saturation != 1.0f) {
                videoEffects.add(HslAdjustment.Builder().adjustSaturation(((clip.saturation - 1.0f) * 100f).coerceIn(-100f, 100f)).build())
            }
            if (clip.brightness != 1.0f) {
                videoEffects.add(HslAdjustment.Builder().adjustLightness(((clip.brightness - 1.0f) * 50f).coerceIn(-100f, 100f)).build())
            }
            if (clip.scale != 1.0f || clip.rotation != 0f || clip.flipH || clip.flipV) {
                videoEffects.add(
                    ScaleAndRotateTransformation.Builder()
                        .setScale(if (clip.flipH) -clip.scale else clip.scale, if (clip.flipV) -clip.scale else clip.scale)
                        .setRotationDegrees(-clip.rotation)
                        .build()
                )
            }

            // Real burned-in Text / Caption OverlayEffect for captions overlapping this video clip
            val overlappingTexts = textClips.filter { tc ->
                tc.startMs < clip.startMs + clip.durationMs && tc.startMs + tc.durationMs > clip.startMs
            }
            if (overlappingTexts.isNotEmpty()) {
                val overlays = overlappingTexts.map { tc ->
                    val span = SpannableString(tc.text).apply {
                        val colorInt = try { android.graphics.Color.parseColor(tc.textColorHex) } catch (_: Exception) { android.graphics.Color.WHITE }
                        setSpan(ForegroundColorSpan(colorInt), 0, length, 0)
                    }
                    val settings = OverlaySettings.Builder()
                        .setAlphaScale(tc.opacity.coerceIn(0f, 1f))
                        .setBackgroundFrameAnchor(0f, -0.68f)
                        .build()
                    TextOverlay.createStaticTextOverlay(span, settings)
                }
                @Suppress("UNCHECKED_CAST")
                videoEffects.add(OverlayEffect(overlays as List<androidx.media3.effect.TextureOverlay>))
            }

            EditedMediaItem.Builder(mediaItem)
                .setRemoveAudio(clip.muted)
                .setEffects(Effects(audioProcessors, videoEffects))
                .build()
        }

        val sequences = mutableListOf(EditedMediaItemSequence(editedVideoItems))

        // Multi-track BGM Audio Sequence (exports all staggered BGMs mixed with video!)
        if (audioClips.isNotEmpty()) {
            val editedBgms = audioClips.map { bgm ->
                val bSpd = bgm.speed.coerceIn(0.25f, 4.0f)
                val bItem = MediaItem.Builder()
                    .setUri(bgm.uri!!)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(bgm.sourceOffsetMs.coerceAtLeast(0L))
                            .setEndPositionMs((bgm.sourceOffsetMs + (bgm.durationMs * bSpd).toLong()).coerceAtLeast(100L))
                            .build()
                    ).build()
                val bProcs = if (bSpd != 1.0f) listOf(SonicAudioProcessor().apply { setSpeed(bSpd) }) else emptyList()
                EditedMediaItem.Builder(bItem)
                    .setRemoveVideo(true)
                    .setEffects(Effects(bProcs, emptyList()))
                    .build()
            }
            sequences.add(EditedMediaItemSequence(editedBgms))
        }

        val composition = Composition.Builder(sequences).build()
        val transformer = Transformer.Builder(context)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    stopPolling()
                    saveToMovies(outFile, onComplete, onError)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    stopPolling()
                    onError(exportException.message ?: "Hardware export failed")
                }
            })
            .build()

        activeTransformer = transformer
        transformer.start(composition, outFile.absolutePath)

        val holder = ProgressHolder()
        progressRunnable = object : Runnable {
            override fun run() {
                val t = activeTransformer ?: return
                val state = t.getProgress(holder)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                if (state != Transformer.PROGRESS_STATE_NOT_STARTED) mainHandler.postDelayed(this, 250L)
            }
        }
        mainHandler.postDelayed(progressRunnable!!, 250L)
    }

    fun exportSrt(clips: List<EditorClip>): String {
        val caps = clips.filter { it.kind == ClipKind.TEXT && it.text.isNotBlank() }.sortedBy { it.startMs }
        if (caps.isEmpty()) return "No caption/text clips to export."
        val sb = StringBuilder()
        caps.forEachIndexed { idx, c ->
            sb.append("${idx + 1}\n")
            sb.append("${srtTime(c.startMs)} --> ${srtTime(c.startMs + c.durationMs)}\n")
            sb.append("${c.text.trim()}\n\n")
        }
        return try {
            val fileName = "JadoonCaptions_${System.currentTimeMillis()}.srt"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/x-subrip")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return "Could not create SRT file."
                context.contentResolver.openOutputStream(uri)?.use { it.write(sb.toString().toByteArray()) }
                "Saved SRT to Downloads/$fileName"
            } else {
                val f = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), fileName)
                f.writeText(sb.toString())
                "Saved SRT to Downloads/$fileName"
            }
        } catch (e: Exception) {
            "SRT export error: ${e.message}"
        }
    }

    private fun srtTime(ms: Long): String {
        val h = ms / 3600000L
        val m = (ms % 3600000L) / 60000L
        val s = (ms % 60000L) / 1000L
        val r = ms % 1000L
        return "%02d:%02d:%02d,%03d".format(h, m, s, r)
    }

    fun cancel() {
        stopPolling()
        activeTransformer?.cancel()
        activeTransformer = null
    }

    private fun stopPolling() {
        progressRunnable?.let { mainHandler.removeCallbacks(it) }
        progressRunnable = null
    }

    private fun saveToMovies(file: File, onComplete: (String) -> Unit, onError: (String) -> Unit) {
        try {
            val fileName = "JadoonStudio_${System.currentTimeMillis()}.mp4"
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/JadoonAgencyStudio")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create MediaStore entry")
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { input -> input.copyTo(out) } }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear(); values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            file.delete()
            onComplete("Saved to Movies/JadoonAgencyStudio/$fileName")
        } catch (e: Exception) {
            onError("Export finished, failed saving to Gallery: ${e.message}")
        }
    }
}
