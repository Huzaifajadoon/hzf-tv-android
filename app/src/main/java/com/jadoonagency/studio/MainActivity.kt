package com.jadoonagency.studio

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.ContextCompat
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

private val Bg0 = Color(0xFF07030D)
private val Glass = Color(0xCC1E1036)
private val GlassStroke = Color(0x44C49CFF)
private val Acc = Color(0xFF9B5CFF)
private val Acc2 = Color(0xFFD6BCFF)
private val TextMain = Color(0xFFF8F5FF)
private val TextMut = Color(0x99EBE1FF)
private val OkGreen = Color(0xFF34D399)
private val ErrRed = Color(0xFFF87171)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Bg0,
                    surface = Glass,
                    primary = Acc,
                    onBackground = TextMain,
                    onSurface = TextMain
                )
            ) {
                JadoonStudioApp()
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun JadoonStudioApp() {
    val context = LocalContext.current
    val exporter = remember { ExportManager(context) }

    var tracks by remember { mutableStateOf(defaultTracks()) }
    var clips by remember { mutableStateOf<List<EditorClip>>(emptyList()) }
    var selectedClipId by remember { mutableStateOf<String?>(null) }
    var playheadMs by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }

    val undoStack = remember { mutableStateListOf<ProjectSnapshot>() }
    val redoStack = remember { mutableStateListOf<ProjectSnapshot>() }

    var showEditSheet by remember { mutableStateOf(false) }
    var editTab by remember { mutableStateOf("Transform") }
    var showAiSheet by remember { mutableStateOf(false) }
    var aiTab by remember { mutableStateOf("Smart AI") }
    var showExportDialog by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableIntStateOf(0) }
    var exportStatus by remember { mutableStateOf("") }
    var isExporting by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf("Ready — import videos directly from phone storage") }
    var isListeningCaptions by remember { mutableStateOf(false) }
    var speechRecognizerRef by remember { mutableStateOf<SpeechRecognizer?>(null) }

    val selectedClip = clips.find { it.id == selectedClipId }
    val totalDurMs = remember(clips) { clips.maxOfOrNull { it.startMs + it.durationMs } ?: 8000L }

    // Hardware-accelerated ExoPlayer streaming directly from content:// URI (zero RAM copy!)
    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply { repeatMode = ExoPlayer.REPEAT_MODE_OFF }
    }
    DisposableEffect(Unit) {
        onDispose {
            speechRecognizerRef?.destroy()
            speechRecognizerRef = null
            exporter.cancel()
            exoPlayer.release()
        }
    }

    val activeVideoClip = remember(clips, playheadMs, selectedClipId) {
        clips.firstOrNull { it.kind == ClipKind.VIDEO && playheadMs in it.startMs..(it.startMs + it.durationMs) }
            ?: clips.firstOrNull { it.id == selectedClipId && it.kind == ClipKind.VIDEO }
            ?: clips.firstOrNull { it.kind == ClipKind.VIDEO }
    }

    LaunchedEffect(activeVideoClip?.id, activeVideoClip?.uri) {
        val uri = activeVideoClip?.uri ?: return@LaunchedEffect
        exoPlayer.setMediaItem(MediaItem.fromUri(uri))
        exoPlayer.prepare()
    }

    LaunchedEffect(activeVideoClip?.speed, activeVideoClip?.volume, activeVideoClip?.muted) {
        activeVideoClip?.let {
            exoPlayer.playbackParameters = PlaybackParameters(it.speed.coerceIn(0.25f, 4f))
            exoPlayer.volume = if (it.muted) 0f else it.volume.coerceIn(0f, 2f)
        }
    }

    LaunchedEffect(isPlaying) {
        exoPlayer.playWhenReady = isPlaying
        while (isPlaying) {
            activeVideoClip?.let { vc ->
                val rel = (exoPlayer.currentPosition - vc.sourceOffsetMs).coerceAtLeast(0L)
                playheadMs = (vc.startMs + (rel / vc.speed).toLong()).coerceIn(0L, totalDurMs)
            }
            delay(50L)
        }
    }

    fun pushUndo() {
        undoStack.add(ProjectSnapshot(tracks, clips, selectedClipId, playheadMs))
        if (undoStack.size > 40) undoStack.removeAt(0)
        redoStack.clear()
    }

    fun doUndo() {
        if (undoStack.isEmpty()) { statusBanner = "Nothing to undo"; return }
        redoStack.add(ProjectSnapshot(tracks, clips, selectedClipId, playheadMs))
        val snap = undoStack.removeAt(undoStack.lastIndex)
        tracks = snap.tracks; clips = snap.clips; selectedClipId = snap.selectedClipId; playheadMs = snap.playheadMs
        statusBanner = "Undone"
    }

    fun doRedo() {
        if (redoStack.isEmpty()) { statusBanner = "Nothing to redo"; return }
        undoStack.add(ProjectSnapshot(tracks, clips, selectedClipId, playheadMs))
        val snap = redoStack.removeAt(redoStack.lastIndex)
        tracks = snap.tracks; clips = snap.clips; selectedClipId = snap.selectedClipId; playheadMs = snap.playheadMs
        statusBanner = "Redone"
    }

    fun updateSelected(transform: (EditorClip) -> EditorClip) {
        val id = selectedClipId ?: return
        clips = clips.map { if (it.id == id) transform(it) else it }
    }

    fun doSplit() {
        val c = selectedClip ?: run { statusBanner = "Select a clip first"; return }
        val splitPoint = playheadMs
        if (splitPoint <= c.startMs + 150L || splitPoint >= c.startMs + c.durationMs - 150L) {
            statusBanner = "Move playhead inside the clip to split"; return
        }
        pushUndo()
        val leftDur = splitPoint - c.startMs
        val rightDur = c.durationMs - leftDur
        val left = c.copy(durationMs = leftDur)
        val right = c.copy(
            id = java.util.UUID.randomUUID().toString(),
            startMs = splitPoint,
            durationMs = rightDur,
            sourceOffsetMs = c.sourceOffsetMs + (leftDur * c.speed).toLong(),
            kfs = emptyList()
        )
        clips = clips.flatMap { if (it.id == c.id) listOf(left, right) else listOf(it) }
        selectedClipId = right.id
        statusBanner = "Split clip at ${formatMs(splitPoint)}"
    }

    fun doTrimLeft() {
        val c = selectedClip ?: return
        if (playheadMs <= c.startMs + 100L || playheadMs >= c.startMs + c.durationMs - 100L) {
            statusBanner = "Move playhead inside the clip"; return
        }
        pushUndo()
        val d = playheadMs - c.startMs
        updateSelected { it.copy(startMs = playheadMs, durationMs = it.durationMs - d, sourceOffsetMs = it.sourceOffsetMs + (d * it.speed).toLong()) }
        statusBanner = "Trimmed left"
    }

    fun doTrimRight() {
        val c = selectedClip ?: return
        if (playheadMs <= c.startMs + 100L || playheadMs >= c.startMs + c.durationMs - 100L) {
            statusBanner = "Move playhead inside the clip"; return
        }
        pushUndo()
        updateSelected { it.copy(durationMs = playheadMs - it.startMs) }
        statusBanner = "Trimmed right"
    }

    fun addTimedCaptions(rawLines: String): Int {
        val parts = rawLines.split("|").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return 0
        pushUndo()
        var cursor = playheadMs
        var lastId: String? = null
        parts.forEach { line ->
            val nc = EditorClip(
                trackId = "L1",
                kind = ClipKind.TEXT,
                name = line.take(16),
                text = line,
                startMs = cursor,
                durationMs = 2500L
            )
            clips = clips + nc
            lastId = nc.id
            cursor += 2500L
        }
        lastId?.let { selectedClipId = it }
        return parts.size
    }

    fun startSpeechRecognitionInternal() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            statusBanner = "Speech recognition unavailable on this device"
            isListeningCaptions = false
            return
        }
        speechRecognizerRef?.destroy()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        speechRecognizerRef = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListeningCaptions = true
                statusBanner = "Listening for captions…"
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { isListeningCaptions = false }
            override fun onError(error: Int) {
                isListeningCaptions = false
                statusBanner = "Caption listening stopped (code $error)"
            }
            override fun onResults(results: Bundle?) {
                isListeningCaptions = false
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                if (!spoken.isNullOrEmpty()) {
                    pushUndo()
                    val nc = EditorClip(
                        trackId = "L1",
                        kind = ClipKind.TEXT,
                        name = spoken.take(16),
                        text = spoken,
                        startMs = playheadMs,
                        durationMs = 3500L
                    )
                    clips = clips + nc
                    selectedClipId = nc.id
                    statusBanner = "Added caption: \"$spoken\""
                } else {
                    statusBanner = "No speech detected"
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        recognizer.startListening(intent)
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startSpeechRecognitionInternal()
        else statusBanner = "Microphone permission denied for voice captions"
    }

    fun triggerVoiceCaptions() {
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (hasPerm) startSpeechRecognitionInternal()
        else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    fun runAiCommands(raw: String): List<String> {
        val (cmds, notes) = JadoonAiParser.expandInput(raw)
        val logs = mutableListOf<String>()
        notes.forEach { logs.add("✓ [Smart AI] $it") }
        if (cmds.isEmpty()) return listOf("✗ No commands entered")
        pushUndo()
        for (cmd in cmds) {
            val l = cmd.lowercase()
            val num = Regex("(-?[\\d.]+)").find(cmd)?.groupValues?.get(1)?.toFloatOrNull()
            when {
                l == "auto captions" -> {
                    triggerVoiceCaptions()
                    logs.add("✓ Started native voice auto-captions")
                }
                l.startsWith("captions ") -> {
                    val body = Regex("\"([^\"]+)\"").find(cmd)?.groupValues?.get(1) ?: cmd.removePrefix("captions ").trim()
                    val count = addTimedCaptions(body)
                    if (count > 0) logs.add("✓ Added $count timed captions")
                    else logs.add("✗ captions needs text (separate lines with |)")
                }
                l.startsWith("add text ") -> {
                    val txt = Regex("\"([^\"]+)\"").find(cmd)?.groupValues?.get(1) ?: cmd.removePrefix("add text ").trim()
                    val nc = EditorClip(trackId = "L1", kind = ClipKind.TEXT, name = txt.take(16), text = txt, startMs = playheadMs, durationMs = 4000L)
                    clips = clips + nc; selectedClipId = nc.id
                    logs.add("✓ Added text \"$txt\"")
                }
                l.startsWith("clip speed ") && num != null -> { updateSelected { it.copy(speed = num.coerceIn(0.25f, 4f)) }; logs.add("✓ Clip speed → ${num}x") }
                l.startsWith("scale ") && num != null -> { updateSelected { it.copy(scale = (num / 100f).coerceIn(0.1f, 3f)) }; logs.add("✓ Scale → ${num.toInt()}%") }
                l.startsWith("rotate ") && num != null -> { updateSelected { it.copy(rotation = num) }; logs.add("✓ Rotate → ${num}°") }
                l.startsWith("opacity ") && num != null -> { updateSelected { it.copy(opacity = (num / 100f).coerceIn(0f, 1f)) }; logs.add("✓ Opacity → ${num.toInt()}%") }
                l == "flip h" -> { updateSelected { it.copy(flipH = !it.flipH) }; logs.add("✓ Flipped H") }
                l == "flip v" -> { updateSelected { it.copy(flipV = !it.flipV) }; logs.add("✓ Flipped V") }
                l.startsWith("blend ") -> { val b = l.removePrefix("blend ").trim(); updateSelected { it.copy(blendMode = b) }; logs.add("✓ Blend → $b") }
                l.startsWith("mask ") -> { val m = l.removePrefix("mask ").trim(); updateSelected { it.copy(mask = m) }; logs.add("✓ Mask → $m") }
                l.startsWith("crop ") -> {
                    val p = Regex("\\d+").findAll(cmd).map { it.value.toFloat() }.toList()
                    if (p.size >= 4) { updateSelected { it.copy(cropT = p[0], cropB = p[1], cropL = p[2], cropR = p[3]) }; logs.add("✓ Cropped ${p.take(4)}") }
                    else logs.add("✗ crop needs 4 numbers")
                }
                l.startsWith("lut ") -> { val lut = cmd.removePrefix("lut ").trim(); updateSelected { it.copy(lut = lut) }; logs.add("✓ LUT → $lut") }
                l.startsWith("bright ") && num != null -> { updateSelected { it.copy(brightness = (num / 100f).coerceIn(0.2f, 2f)) }; logs.add("✓ Brightness → ${num.toInt()}%") }
                l.startsWith("contrast ") && num != null -> { updateSelected { it.copy(contrast = (num / 100f).coerceIn(0.2f, 2f)) }; logs.add("✓ Contrast → ${num.toInt()}%") }
                l.startsWith("sat ") && num != null -> { updateSelected { it.copy(saturation = (num / 100f).coerceIn(0f, 2.5f)) }; logs.add("✓ Saturation → ${num.toInt()}%") }
                l.startsWith("text ") -> {
                    val txt = Regex("\"([^\"]+)\"").find(cmd)?.groupValues?.get(1) ?: cmd.removePrefix("text ").trim()
                    updateSelected { it.copy(text = txt, name = txt.take(16)) }
                    logs.add("✓ Updated text → \"$txt\"")
                }
                l.startsWith("color ") -> { val hex = cmd.removePrefix("color ").trim(); updateSelected { it.copy(textColorHex = hex) }; logs.add("✓ Color → $hex") }
                l.startsWith("size ") && num != null -> { updateSelected { it.copy(fontSizeSp = num.coerceIn(12f, 96f)) }; logs.add("✓ Size → ${num.toInt()}") }
                l.startsWith("glow ") && num != null -> { updateSelected { it.copy(glow = num.coerceIn(0f, 60f)) }; logs.add("✓ Glow → ${num.toInt()}") }
                l.startsWith("volume ") && num != null -> { updateSelected { it.copy(volume = (num / 100f).coerceIn(0f, 2f)) }; logs.add("✓ Volume → ${num.toInt()}%") }
                l == "mute" -> { updateSelected { it.copy(muted = !it.muted) }; logs.add("✓ Toggled mute") }
                l == "split" -> { doSplit(); logs.add("✓ Split") }
                l == "delete left" -> { doTrimLeft(); logs.add("✓ Trimmed left") }
                l == "delete right" -> { doTrimRight(); logs.add("✓ Trimmed right") }
                l == "delete" -> { selectedClipId?.let { id -> clips = clips.filterNot { it.id == id }; selectedClipId = clips.firstOrNull()?.id; logs.add("✓ Deleted clip") } ?: logs.add("✗ No clip selected") }
                l.startsWith("seek ") && num != null -> { playheadMs = (num * 1000L).toLong().coerceIn(0L, totalDurMs); logs.add("✓ Seek → ${num}s") }
                l == "keyframe" -> {
                    val c = selectedClip
                    if (c != null) {
                        val kt = ((playheadMs - c.startMs).coerceAtLeast(0L)) / 1000f
                        updateSelected { it.copy(kfs = it.kfs + Keyframe(kt, it.offsetX, it.offsetY, it.scale, it.rotation, it.opacity)) }
                        logs.add("✓ Keyframe added @ ${"%.1f".format(kt)}s")
                    } else logs.add("✗ Select a clip")
                }
                l == "keyframe clear" -> { updateSelected { it.copy(kfs = emptyList()) }; logs.add("✓ Keyframes cleared") }
                l.startsWith("easing ") -> {
                    val eid = l.removePrefix("easing ").trim()
                    val preset = EASING_PRESETS.firstOrNull { it.id == eid }
                    if (preset != null) {
                        updateSelected { it.copy(easingId = preset.id, kfCurve = preset.curve) }
                        logs.add("✓ Easing → ${preset.label}")
                    } else logs.add("✗ Unknown easing: $eid")
                }
                l.startsWith("curve ") -> {
                    val p = Regex("(-?[\\d.]+)").findAll(cmd).mapNotNull { it.value.toFloatOrNull() }.toList()
                    if (p.size >= 4) {
                        val c = listOf(p[0].coerceIn(0f, 1f), p[1], p[2].coerceIn(0f, 1f), p[3])
                        updateSelected { it.copy(easingId = "custom", kfCurve = c) }
                        logs.add("✓ Custom bezier curve → ${c.joinToString(", ")}")
                    } else logs.add("✗ curve needs 4 numbers: x1 y1 x2 y2")
                }
                l == "export srt" -> {
                    val msg = exporter.exportSrt(clips)
                    logs.add("✓ $msg")
                }
                l == "undo" -> { doUndo(); logs.add("✓ Undone") }
                l == "redo" -> { doRedo(); logs.add("✓ Redone") }
                l == "export mp4" -> { showAiSheet = false; showExportDialog = true; logs.add("✓ Opened Export") }
                else -> logs.add("✗ Unrecognized: $cmd")
            }
        }
        statusBanner = logs.firstOrNull() ?: "Done"
        return logs
    }

    // Native direct-disk file picker (zero RAM copy even for 2 GB Beast Games episodes!)
    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        pushUndo()
        uris.forEach { uri ->
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {}
            val mime = context.contentResolver.getType(uri) ?: ""
            val kind = when {
                mime.startsWith("audio") -> ClipKind.AUDIO
                mime.startsWith("image") -> ClipKind.IMAGE
                else -> ClipKind.VIDEO
            }
            val name = queryDisplayName(context.contentResolver, uri)
            val durMs = if (kind == ClipKind.IMAGE) 4000L else queryDurationMs(context, uri)
            val trackId = if (kind == ClipKind.AUDIO) "S1" else "L1"
            val startAt = clips.filter { it.trackId == trackId }.maxOfOrNull { it.startMs + it.durationMs } ?: 0L
            val clip = EditorClip(trackId = trackId, kind = kind, name = name, uri = uri, startMs = startAt, durationMs = durMs)
            clips = clips + clip
            selectedClipId = clip.id
            statusBanner = "Imported $name (direct disk stream, 0 auto-keyframes)"
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(Bg0).systemBarsPadding()) {
        // TOP BAR
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier.size(34.dp).clip(CircleShape).background(Acc.copy(alpha = 0.25f)).border(1.dp, Acc2, CircleShape),
                contentAlignment = Alignment.Center
            ) { Text("JA", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = TextMain) }
            PillBtn("✦ Jadoon AI", accent = true) { showAiSheet = true }
            Spacer(Modifier.weight(1f))
            PillBtn("+ Import", primary = true) { mediaPicker.launch(arrayOf("video/*", "audio/*", "image/*")) }
            PillBtn("↓ Export") { showExportDialog = true }
        }

        // HARDWARE VIDEO PREVIEW STAGE
        Box(
            modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(16.dp)).background(Color.Black).border(1.dp, GlassStroke, RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (activeVideoClip?.uri != null) {
                val localSec = ((playheadMs - activeVideoClip.startMs).coerceAtLeast(0L)) / 1000f
                val interp = interpolateClipTransform(activeVideoClip, localSec)
                AndroidView(
                    factory = { ctx -> PlayerView(ctx).apply { useController = false; player = exoPlayer } },
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        translationX = interp.x
                        translationY = interp.y
                        scaleX = (if (activeVideoClip.flipH) -1f else 1f) * interp.scale
                        scaleY = (if (activeVideoClip.flipV) -1f else 1f) * interp.scale
                        rotationZ = interp.rotation
                        alpha = interp.opacity
                    }
                )
            } else {
                Text("Tap + Import to load any video or BGM directly from storage", color = TextMut, fontSize = 12.sp)
            }
            // Live text/caption overlay preview
            clips.filter { it.kind == ClipKind.TEXT && playheadMs in it.startMs..(it.startMs + it.durationMs) }.forEach { tc ->
                val tSec = ((playheadMs - tc.startMs).coerceAtLeast(0L)) / 1000f
                val tInterp = interpolateClipTransform(tc, tSec)
                val baseColor = parseHexColor(tc.textColorHex)
                Text(
                    text = tc.text,
                    color = baseColor,
                    fontSize = tc.fontSizeSp.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = TextStyle(
                        shadow = if (tc.glow > 0f) Shadow(color = baseColor, offset = Offset.Zero, blurRadius = tc.glow) else null
                    ),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp)
                        .graphicsLayer {
                            translationX = tInterp.x
                            translationY = tInterp.y
                            scaleX = tInterp.scale
                            scaleY = tInterp.scale
                            rotationZ = tInterp.rotation
                            alpha = tInterp.opacity
                        }
                        .background(Color(0xAA0A0514), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        // TRANSPORT BAR
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PillBtn("↩") { doUndo() }
            PillBtn("↪") { doRedo() }
            Button(
                onClick = { isPlaying = !isPlaying },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Bg0),
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.size(40.dp)
            ) { Text(if (isPlaying) "⏸" else "▶", fontSize = 15.sp, fontWeight = FontWeight.Bold) }
            Text("${formatMs(playheadMs)} / ${formatMs(totalDurMs)}", fontSize = 11.sp, color = Acc2)
            Spacer(Modifier.weight(1f))
            selectedClip?.let {
                if (it.kind == ClipKind.VIDEO || it.kind == ClipKind.AUDIO) {
                    Text("${"%.2f".format(it.speed)}x", fontSize = 11.sp, color = OkGreen, fontWeight = FontWeight.Bold)
                }
            }
        }

        // EDIT TOOLS STRIP
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            PillBtn("✂ Split") { doSplit() }
            PillBtn("← Cut") { doTrimLeft() }
            PillBtn("Cut →") { doTrimRight() }
            PillBtn("+ Text") {
                pushUndo()
                val nc = EditorClip(trackId = "L1", kind = ClipKind.TEXT, name = "Title", text = "NEW TITLE", startMs = playheadMs, durationMs = 4000L)
                clips = clips + nc; selectedClipId = nc.id; showEditSheet = true; editTab = "Text"
            }
            PillBtn("Mute") { pushUndo(); updateSelected { it.copy(muted = !it.muted) } }
            PillBtn("Delete", danger = true) {
                selectedClipId?.let { id -> pushUndo(); clips = clips.filterNot { it.id == id }; selectedClipId = clips.firstOrNull()?.id }
            }
        }

        // TIMELINE
        Column(
            modifier = Modifier.fillMaxWidth().height(168.dp).background(Color(0xDD0A0513))
                .border(1.dp, GlassStroke)
        ) {
            Slider(
                value = playheadMs.toFloat().coerceIn(0f, totalDurMs.coerceAtLeast(1L).toFloat()),
                onValueChange = { nv ->
                    playheadMs = nv.toLong()
                    activeVideoClip?.let { vc ->
                        val rel = ((playheadMs - vc.startMs).coerceAtLeast(0L) * vc.speed).toLong()
                        exoPlayer.seekTo(vc.sourceOffsetMs + rel)
                    }
                },
                valueRange = 0f..totalDurMs.coerceAtLeast(1L).toFloat(),
                modifier = Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 12.dp),
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Acc)
            )
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp)) {
                items(tracks, key = { it.id }) { track ->
                    val rowClips = clips.filter { it.trackId == track.id }.sortedBy { it.startMs }
                    Row(
                        modifier = Modifier.fillMaxWidth().height(54.dp).padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.width(66.dp).fillMaxHeight()
                                .background(if (track.isAudio) Color(0x2234D399) else Color(0x229B5CFF), RoundedCornerShape(8.dp))
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.CenterStart
                        ) { Text(track.name, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (track.isAudio) OkGreen else Acc2) }
                        Spacer(Modifier.width(6.dp))
                        Row(
                            modifier = Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            rowClips.forEach { clip ->
                                val isSel = clip.id == selectedClipId
                                val clipW = ((clip.durationMs / 1000f) * 28f).coerceAtLeast(72f).dp
                                Box(
                                    modifier = Modifier.width(clipW).fillMaxHeight()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (clip.kind == ClipKind.AUDIO) Color(0xAA065F46) else if (clip.kind == ClipKind.TEXT) Color(0xAADB2777) else Color(0xAA5B21B6))
                                        .border(if (isSel) 2.dp else 1.dp, if (isSel) Color.White else GlassStroke, RoundedCornerShape(8.dp))
                                        .clickable { selectedClipId = clip.id }
                                        .padding(horizontal = 8.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Text(
                                        "${clip.name}${if (clip.kfs.isNotEmpty()) " ◆${clip.kfs.size}" else ""}",
                                        fontSize = 11.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
            // FOOTER — Pinned Edit button ALWAYS visible on right!
            Row(
                modifier = Modifier.fillMaxWidth().background(Color(0xFF0A0513)).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(statusBanner, fontSize = 11.sp, color = TextMut, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                PillBtn("Edit", primary = true) {
                    if (selectedClip == null) statusBanner = "Import or tap a clip first"
                    else showEditSheet = true
                }
            }
        }
    }

    // CUSTOM PURPLE-GLASS INSPECTOR SHEET
    if (showEditSheet && selectedClip != null) {
        AlertDialog(
            onDismissRequest = { showEditSheet = false },
            containerColor = Glass,
            title = { Text("Inspector · ${selectedClip.name}", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Transform", "Crop & Mask", "Color", "Text", "Audio", "Keyframes").forEach { tab ->
                            PillBtn(tab, primary = editTab == tab) { editTab = tab }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    when (editTab) {
                        "Transform" -> {
                            SliderItem("Clip Speed (Slow-Mo)", selectedClip.speed, 0.25f..4f, "${"%.2f".format(selectedClip.speed)}x") { v -> updateSelected { it.copy(speed = v) } }
                            SliderItem("Scale", selectedClip.scale, 0.1f..3f, "${(selectedClip.scale * 100).toInt()}%") { v -> updateSelected { it.copy(scale = v) } }
                            SliderItem("Rotate", selectedClip.rotation, -180f..180f, "${selectedClip.rotation.toInt()}°") { v -> updateSelected { it.copy(rotation = v) } }
                            SliderItem("Opacity", selectedClip.opacity, 0f..1f, "${(selectedClip.opacity * 100).toInt()}%") { v -> updateSelected { it.copy(opacity = v) } }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PillBtn("Flip H", primary = selectedClip.flipH) { updateSelected { it.copy(flipH = !it.flipH) } }
                                PillBtn("Flip V", primary = selectedClip.flipV) { updateSelected { it.copy(flipV = !it.flipV) } }
                            }
                        }
                        "Crop & Mask" -> {
                            SliderItem("Crop Top", selectedClip.cropT, 0f..45f, "${selectedClip.cropT.toInt()}%") { v -> updateSelected { it.copy(cropT = v) } }
                            SliderItem("Crop Bottom", selectedClip.cropB, 0f..45f, "${selectedClip.cropB.toInt()}%") { v -> updateSelected { it.copy(cropB = v) } }
                            SliderItem("Crop Left", selectedClip.cropL, 0f..45f, "${selectedClip.cropL.toInt()}%") { v -> updateSelected { it.copy(cropL = v) } }
                            SliderItem("Crop Right", selectedClip.cropR, 0f..45f, "${selectedClip.cropR.toInt()}%") { v -> updateSelected { it.copy(cropR = v) } }
                            Spacer(Modifier.height(6.dp))
                            Text("Mask: ${selectedClip.mask}", fontSize = 11.sp, color = Acc2)
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("none", "circle", "roundrect", "diamond").forEach { m ->
                                    PillBtn(m, primary = selectedClip.mask == m) { updateSelected { it.copy(mask = m) } }
                                }
                            }
                        }
                        "Color" -> {
                            Text("LUT Preset: ${selectedClip.lut}", fontSize = 11.sp, color = Acc2)
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("None", "Cinema", "Noir", "Moody", "Vivid", "Warm", "Cool").forEach { lut ->
                                    PillBtn(lut, primary = selectedClip.lut.equals(lut, ignoreCase = true)) { updateSelected { it.copy(lut = lut) } }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            SliderItem("Contrast", selectedClip.contrast, 0.2f..2f, "${(selectedClip.contrast * 100).toInt()}%") { v -> updateSelected { it.copy(contrast = v) } }
                            SliderItem("Saturation", selectedClip.saturation, 0f..2.5f, "${(selectedClip.saturation * 100).toInt()}%") { v -> updateSelected { it.copy(saturation = v) } }
                            SliderItem("Brightness", selectedClip.brightness, 0.2f..2f, "${(selectedClip.brightness * 100).toInt()}%") { v -> updateSelected { it.copy(brightness = v) } }
                            Text("Blend Mode: ${selectedClip.blendMode}", fontSize = 11.sp, color = Acc2)
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("normal", "screen", "multiply", "overlay", "darken", "lighten").forEach { m ->
                                    PillBtn(m, primary = selectedClip.blendMode == m) { updateSelected { it.copy(blendMode = m) } }
                                }
                            }
                        }
                        "Text" -> {
                            var draft by remember(selectedClip.id) { mutableStateOf(selectedClip.text) }
                            OutlinedTextField(value = draft, onValueChange = { draft = it; updateSelected { c -> c.copy(text = it, name = it.take(16)) } }, label = { Text("Caption / Title") }, modifier = Modifier.fillMaxWidth())
                            SliderItem("Size", selectedClip.fontSizeSp, 12f..72f, "${selectedClip.fontSizeSp.toInt()}sp") { v -> updateSelected { it.copy(fontSizeSp = v) } }
                            SliderItem("Glow", selectedClip.glow, 0f..50f, "${selectedClip.glow.toInt()}") { v -> updateSelected { it.copy(glow = v) } }
                            Text("Blend Mode", fontSize = 11.sp, color = Acc2)
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("normal", "screen", "multiply", "overlay").forEach { m ->
                                    PillBtn(m, primary = selectedClip.blendMode == m) { updateSelected { it.copy(blendMode = m) } }
                                }
                            }
                        }
                        "Audio" -> {
                            SliderItem("Volume", selectedClip.volume, 0f..2f, "${(selectedClip.volume * 100).toInt()}%") { v -> updateSelected { it.copy(volume = v) } }
                            PillBtn(if (selectedClip.muted) "Unmute Clip" else "Mute Clip", danger = selectedClip.muted) { updateSelected { it.copy(muted = !it.muted) } }
                        }
                        "Keyframes" -> {
                            SliderItem("Position X", selectedClip.offsetX, -300f..300f, "${selectedClip.offsetX.toInt()}px") { v -> updateSelected { it.copy(offsetX = v) } }
                            SliderItem("Position Y", selectedClip.offsetY, -300f..300f, "${selectedClip.offsetY.toInt()}px") { v -> updateSelected { it.copy(offsetY = v) } }
                            Text("Easing: ${selectedClip.easingId}", fontSize = 11.sp, color = Acc2)
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                EASING_PRESETS.forEach { preset ->
                                    PillBtn(preset.label, primary = selectedClip.easingId == preset.id) {
                                        updateSelected { it.copy(easingId = preset.id, kfCurve = preset.curve) }
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("Saved keyframes: ${selectedClip.kfs.size}", fontSize = 12.sp, color = Acc2)
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PillBtn("◆ Add Keyframe", primary = true) {
                                    val kt = ((playheadMs - selectedClip.startMs).coerceAtLeast(0L)) / 1000f
                                    updateSelected { it.copy(kfs = it.kfs + Keyframe(kt, it.offsetX, it.offsetY, it.scale, it.rotation, it.opacity)) }
                                }
                                PillBtn("Clear", danger = true) { updateSelected { it.copy(kfs = emptyList()) } }
                            }
                        }
                    }
                }
            },
            confirmButton = { PillBtn("Done", primary = true) { showEditSheet = false } }
        )
    }

    // JADOON AI SHEET (SMART LOCAL AI — ZERO 401 ERRORS, 100% OFFLINE)
    if (showAiSheet) {
        var prompt by remember { mutableStateOf("") }
        var logs by remember { mutableStateOf(listOf("Smart Local AI ready. Type commands OR plain English!")) }
        AlertDialog(
            onDismissRequest = { showAiSheet = false },
            containerColor = Glass,
            title = { Text("✦ Jadoon AI (Smart Local)", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PillBtn("Smart AI", primary = aiTab == "Smart AI") { aiTab = "Smart AI" }
                        PillBtn("Command List", primary = aiTab == "Command List") { aiTab = "Command List" }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (aiTab == "Smart AI") {
                        OutlinedTextField(
                            value = prompt,
                            onValueChange = { prompt = it },
                            placeholder = { Text("e.g. Make this clip slow motion, lut cinema, add title saying \"SALE\"", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth().height(110.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PillBtn("▶ Run Smart AI", primary = true) { logs = runAiCommands(prompt) }
                            PillBtn(if (isListeningCaptions) "Listening…" else "🎙 Voice Captions", accent = true) {
                                triggerVoiceCaptions()
                                logs = listOf("✓ Listening via native Android SpeechRecognizer…") + logs
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Column(
                            modifier = Modifier.fillMaxWidth().background(Color(0xAA06030E), RoundedCornerShape(10.dp)).padding(8.dp)
                        ) {
                            logs.forEach { ln ->
                                Text(ln, fontSize = 11.sp, color = if (ln.startsWith("✓")) OkGreen else if (ln.startsWith("✗")) ErrRed else Acc2)
                            }
                        }
                    } else {
                        JadoonAiParser.CMD_DOCS.forEach { doc ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).background(Color(0x22FFFFFF), RoundedCornerShape(8.dp)).padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(doc.command, fontSize = 11.sp, color = Acc2, fontWeight = FontWeight.Bold)
                                    Text(doc.desc, fontSize = 11.sp, color = TextMut)
                                }
                                PillBtn("Run") { logs = runAiCommands(doc.command); aiTab = "Smart AI" }
                            }
                        }
                    }
                }
            },
            confirmButton = { PillBtn("Close") { showAiSheet = false } }
        )
    }

    // HARDWARE MP4 EXPORT DIALOG
    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { if (!isExporting) showExportDialog = false },
            containerColor = Glass,
            title = { Text("Export Hardware MP4", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Uses Android Media3 hardware H.264/AAC encoding (saves to Movies/JadoonAgencyStudio).", fontSize = 12.sp, color = TextMut)
                    if (isExporting) {
                        LinearProgressIndicator(progress = { exportProgress / 100f }, modifier = Modifier.fillMaxWidth(), color = Acc)
                        Text("Exporting: $exportProgress%", fontSize = 12.sp, color = Acc2)
                    }
                    if (exportStatus.isNotEmpty()) Text(exportStatus, fontSize = 11.sp, color = OkGreen)
                }
            },
            confirmButton = {
                if (isExporting) {
                    PillBtn("Cancel", danger = true) { exporter.cancel(); isExporting = false; exportStatus = "Cancelled" }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PillBtn("Export .SRT") { exportStatus = exporter.exportSrt(clips) }
                        PillBtn("Export MP4", primary = true) {
                        isExporting = true; exportProgress = 0; exportStatus = ""
                        exporter.exportTimelineMp4(
                            clips = clips,
                            onProgress = { p -> exportProgress = p },
                            onComplete = { msg -> isExporting = false; exportProgress = 100; exportStatus = msg },
                            onError = { err -> isExporting = false; exportStatus = "✗ $err" }
                        )
                        }
                    }
                }
            },
            dismissButton = { if (!isExporting) PillBtn("Close") { showExportDialog = false } }
        )
    }
}

@Composable
private fun PillBtn(label: String, primary: Boolean = false, accent: Boolean = false, danger: Boolean = false, onClick: () -> Unit) {
    val bg = when {
        primary -> Color.White
        accent -> Acc.copy(alpha = 0.42f)
        danger -> Color(0x33F87171)
        else -> Color(0x14FFFFFF)
    }
    val fg = when {
        primary -> Bg0
        danger -> ErrRed
        else -> TextMain
    }
    Box(
        modifier = Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(99.dp))
            .background(bg).border(1.dp, if (primary) Color.White else GlassStroke, RoundedCornerShape(99.dp))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1) }
}

@Composable
private fun SliderItem(label: String, value: Float, range: ClosedFloatingPointRange<Float>, display: String, onChange: (Float) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 11.sp, color = TextMut)
            Text(display, fontSize = 11.sp, color = Acc2, fontWeight = FontWeight.Bold)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Acc))
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val m = totalSec / 60L
    val s = totalSec % 60L
    return "%02d:%02d".format(m, s)
}

private fun parseHexColor(hex: String): Color = try {
    Color(android.graphics.Color.parseColor(hex))
} catch (_: Exception) {
    Color.White
}

private fun queryDisplayName(resolver: android.content.ContentResolver, uri: Uri): String {
    resolver.query(uri, null, null, null, null)?.use { c ->
        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && c.moveToFirst()) return c.getString(idx) ?: "Clip"
    }
    return uri.lastPathSegment ?: "Clip"
}

private fun queryDurationMs(context: android.content.Context, uri: Uri): Long {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(context, uri)
        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 4000L
    } catch (_: Exception) {
        4000L
    } finally {
        try { r.release() } catch (_: Exception) {}
    }
}
