package com.aidjremixstudio

import android.media.MediaPlayer
import android.media.audiofx.Equalizer
import android.media.audiofx.BassBoost
import android.media.audiofx.Virtualizer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import java.util.Locale
import java.io.File
import kotlinx.coroutines.withContext

private val Ink = Color(0xFF0B0D13)
private val Panel = Color(0xFF171B26)
private val Panel2 = Color(0xFF202637)
private val Gold = Color(0xFFE8C66A)
private val Muted = Color(0xFF9BA3B5)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(11, 13, 19)
        window.navigationBarColor = android.graphics.Color.rgb(11, 13, 19)
        setContent { MaterialTheme(colorScheme = darkColorScheme(
            background = Ink, surface = Panel, primary = Gold,
            onPrimary = Ink, onBackground = Color.White, onSurface = Color.White
        )) { RemixDashboard() } }
    }
}

@Composable
private fun RemixDashboard() {
    val context = LocalContext.current
    var songName by remember { mutableStateOf("No track imported") }
    var songUri by remember { mutableStateOf<Uri?>(null) }
    var trackBUri by remember { mutableStateOf<Uri?>(null) }
    var trackBName by remember { mutableStateOf("Belum ada lagu B") }
    var trackBBpm by remember { mutableFloatStateOf(120f) }
    var transitionBars by remember { mutableIntStateOf(4) }
    var outputSampleRate by remember { mutableIntStateOf(44100) }
    var dualMixStatus by remember { mutableStateOf("Impor dua lagu untuk membuat Auto DJ Mix.") }
    var liveDjPlayer by remember { mutableStateOf<LiveDualTrackPlayer?>(null) }
    var liveDjCrossfade by remember { mutableFloatStateOf(0f) }
    var liveDjStatus by remember { mutableStateOf("Live deck siap setelah Track A dan B diimpor.") }
    var isPlaying by remember { mutableStateOf(false) }
    var remixPreviewPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var remixPreviewFile by remember { mutableStateOf<File?>(null) }
    var isRenderingPreview by remember { mutableStateOf(false) }
    var isRemixPreviewPlaying by remember { mutableStateOf(false) }
    var duration by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var selectedMode by remember { mutableStateOf("AUTO REMIX") }
    var selectedGenre by remember { mutableStateOf("DJ Remix") }
    var presetFeedback by remember { mutableStateOf("Pilih genre, lalu tekan Terapkan Preset Genre.") }
    var bpm by remember { mutableFloatStateOf(128f) }
    var sourceBpm by remember { mutableFloatStateOf(120f) }
    var isDetectingBpm by remember { mutableStateOf(false) }
    var bpmDetectionStatus by remember { mutableStateOf("Belum mendeteksi BPM") }
    var intensity by remember { mutableFloatStateOf(65f) }
    var status by remember { mutableStateOf("Import a song to get started") }
    var isExporting by remember { mutableStateOf(false) }
    var stemModelReady by remember { mutableStateOf(StemModelManager.isDownloaded(context)) }
    var modelBusy by remember { mutableStateOf(false) }
    var modelProgress by remember { mutableIntStateOf(0) }
    var isSeparating by remember { mutableStateOf(false) }
    var separationProgress by remember { mutableIntStateOf(0) }
    var separationJob by remember { mutableStateOf<Job?>(null) }
    var mixerFiles by remember { mutableStateOf(StemSeparationProcessor.mixerStemFiles(context).takeIf { files -> files.all { it.exists() && it.length() > 44L } }) }
    var mixerPlaying by remember { mutableStateOf(false) }
    var mixerVolumes by remember { mutableStateOf(listOf(0.85f, 0.85f, 0.85f, 0.85f)) }
    var mixerMutes by remember { mutableStateOf(listOf(false, false, false, false)) }
    var mixerSolo by remember { mutableIntStateOf(-1) }
    var mixerMasterVolume by remember { mutableFloatStateOf(0.90f) }
    var mixerLimiterEnabled by remember { mutableStateOf(true) }
    var beatEnabled by remember { mutableStateOf(false) }
    var beatStyle by remember { mutableStateOf("Basic") }
    var beatLevel by remember { mutableFloatStateOf(55f) }
    var performanceMode by remember { mutableStateOf("Off") }
    var performanceAmount by remember { mutableFloatStateOf(75f) }
    var filterMode by remember { mutableStateOf("Off") }
    var filterDepth by remember { mutableFloatStateOf(65f) }
    var echoMode by remember { mutableStateOf("Off") }
    var echoDepth by remember { mutableFloatStateOf(35f) }
    var eqLowDb by remember { mutableFloatStateOf(0f) }
    var eqMidDb by remember { mutableFloatStateOf(0f) }
    var eqHighDb by remember { mutableFloatStateOf(0f) }
    var compressorAmount by remember { mutableFloatStateOf(35f) }
    var limiterCeilingDb by remember { mutableFloatStateOf(-1f) }
    var outputGainDb by remember { mutableFloatStateOf(0f) }
    var mixerStatus by remember { mutableStateOf("Pisahkan lagu untuk membuka mixer 4 stem.") }
    var mixerPlayer by remember { mutableStateOf<StemMixerPlayer?>(null) }
    var modelStatus by remember { mutableStateOf(if (stemModelReady) "Model file found • verify runtime" else "AI stem model belum diunduh • 52 MB") }
    val scope = rememberCoroutineScope()
    val trackBPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            trackBUri = uri
            trackBName = uri.lastPathSegment?.substringAfterLast('/') ?: "Imported track B"
            dualMixStatus = "Lagu B siap. Atur BPM lalu ekspor Auto DJ Mix."
        }
    }
    val dualMixExportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { target ->
        val first = songUri
        val second = trackBUri
        if (target != null && first != null && second != null) {
            scope.launch {
                isExporting = true
                dualMixStatus = "Mendekode dua lagu dan menyelaraskan tempo…"
                val pcmA = File.createTempFile("dj_track_a_", ".pcm", context.cacheDir)
                val pcmB = File.createTempFile("dj_track_b_", ".pcm", context.cacheDir)
                try {
                    withContext(Dispatchers.IO) {
                        // DualTrackAutoMixEngine expects normalized 44.1 kHz source PCM;
                        // it performs the selected-rate conversion exactly once before WSOLA.
                        AudioPcmDecoder.decodeToStereoPcm16(context, first, pcmA, 44100)
                        AudioPcmDecoder.decodeToStereoPcm16(context, second, pcmB, 44100)
                    }
                    dualMixStatus = "Membuat crossfade sesuai ketukan…"
                    DualTrackAutoMixEngine.export(context, pcmA, pcmB, target, sourceBpm, trackBBpm, bpm, transitionBars, outputSampleRate)
                    dualMixStatus = "Auto DJ Mix berhasil diekspor sebagai WAV."
                } catch (e: Exception) {
                    dualMixStatus = "Auto DJ Mix gagal: ${e.message ?: "format audio tidak didukung"}"
                } finally {
                    pcmA.delete()
                    pcmB.delete()
                    isExporting = false
                }
            }
        }
    }

    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/mpeg")) { target ->
        val source = songUri
        if (target != null && source != null) {
            scope.launch {
                isExporting = true
                status = "Memproses remix dan mengodekan MP3…"
                try {
                    AudioRemixProcessor.exportMp3(context, source, target, selectedGenre, intensity.toInt(), outputSampleRate)
                    status = "MP3 berhasil diekspor."
                } catch (e: Exception) {
                    status = "Export failed: ${e.message ?: "unsupported audio"}"
                } finally { isExporting = false }
            }
        }
    }
    val stemMixExportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { target ->
        val files = mixerFiles
        if (target != null && files != null) {
            scope.launch {
                isExporting = true
                mixerStatus = "Mengekspor hasil gabungan 4 stem…"
                try {
                    StemMixExporter.export(context, files, target, mixerVolumes, mixerMutes, mixerSolo, mixerMasterVolume, mixerLimiterEnabled, sourceBpm, bpm, beatEnabled, beatStyle, beatLevel / 100f, performanceMode, performanceAmount / 100f, filterMode, filterDepth / 100f, echoMode, echoDepth / 100f, eqLowDb, eqMidDb, eqHighDb, compressorAmount, limiterCeilingDb, outputGainDb, selectedGenre, outputSampleRate)
                    mixerStatus = "Mix WAV berhasil disimpan."
                } catch (e: Exception) {
                    mixerStatus = "Ekspor mix gagal: ${e.message ?: "periksa ruang penyimpanan"}"
                } finally { isExporting = false }
            }
        }
    }
        val stemZipPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { target ->
        val source = songUri
        if (target != null && source != null) {
            separationProgress = 0
            separationJob = scope.launch {
                isSeparating = true
                modelStatus = "Memproses seluruh lagu dengan SCNet…"
                try {
                    StemSeparationProcessor.exportFullTrackZip(context, source, target) { value ->
                        separationProgress = value
                        modelStatus = "Memisahkan audio… $value%"
                    }
                    modelStatus = "Berhasil: ZIP berisi 4 stem sepanjang lagu."
                    mixerFiles = StemSeparationProcessor.mixerStemFiles(context).takeIf { files -> files.all { it.exists() && it.length() > 44L } }
                    mixerStatus = if (mixerFiles != null) "4 stem siap diputar dan di-mix." else "Stem tersimpan; mixer belum siap."
                } catch (e: CancellationException) {
                    modelStatus = "Pemisahan dibatalkan."
                    throw e
                } catch (e: Exception) {
                    modelStatus = "Pemisahan gagal: ${e.message ?: "format audio tidak didukung"}"
                } finally {
                    isSeparating = false
                    separationJob = null
                }
            }
        }
    }
    var equalizer by remember { mutableStateOf<Equalizer?>(null) }
    var bassBoost by remember { mutableStateOf<BassBoost?>(null) }
    var virtualizer by remember { mutableStateOf<Virtualizer?>(null) }
    val player = remember { MediaPlayer() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {}
            try {
                player.reset()
                val afd = context.contentResolver.openAssetFileDescriptor(uri, "r")
                if (afd != null) {
                    player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    afd.close()
                    player.setOnPreparedListener {
                        duration = it.duration
                        try {
                            equalizer?.release()
                            bassBoost?.release()
                            virtualizer?.release()
                            equalizer = Equalizer(0, it.audioSessionId).apply { enabled = true }
                            bassBoost = BassBoost(0, it.audioSessionId).apply { enabled = true }
                            virtualizer = Virtualizer(0, it.audioSessionId).apply { enabled = true }
                        } catch (_: Exception) {
                            status = "Audio ready; device effects are not supported"
                        }
                        position = 0
                        songUri = uri
                        isPlaying = false
                        status = "Audio ready for preview"
                    }
                    player.setOnCompletionListener { isPlaying = false; position = 0 }
                    player.setOnErrorListener { _, _, _ ->
                        isPlaying = false
                        status = "Could not play this audio file"
                        true
                    }
                    player.prepareAsync()
                    songName = uri.lastPathSegment?.substringAfterLast('/') ?: "Imported audio"
                    status = "Loading audio…"
                }
            } catch (e: Exception) {
                status = "Import failed: unsupported or unreadable audio"
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try { equalizer?.release() } catch (_: Exception) {}
            try { bassBoost?.release() } catch (_: Exception) {}
            try { virtualizer?.release() } catch (_: Exception) {}
            try { player.release() } catch (_: Exception) {}
            try { remixPreviewPlayer?.release() } catch (_: Exception) {}
            try { remixPreviewFile?.delete() } catch (_: Exception) {}
            try { mixerPlayer?.stop() } catch (_: Exception) {}
            try { liveDjPlayer?.release() } catch (_: Exception) {}
        }
    }

    LaunchedEffect(intensity, selectedGenre, outputSampleRate, equalizer, bassBoost, virtualizer) {
        try { remixPreviewPlayer?.release() } catch (_: Exception) {}
        remixPreviewPlayer = null
        remixPreviewFile?.delete()
        remixPreviewFile = null
        isRemixPreviewPlaying = false
        val amount = intensity.toInt().coerceIn(0, 100)
        try {
            bassBoost?.setStrength((amount * 10).toShort())
            virtualizer?.setStrength((amount * 7).coerceIn(0, 1000).toShort())
            equalizer?.let { eq ->
                val range = eq.bandLevelRange
                for (band in 0 until eq.numberOfBands) {
                    val hz = eq.getCenterFreq(band.toShort()) / 1000
                    val genreBoost = when (selectedGenre) {
                        "Funkot", "Breakbeat", "DJ Remix", "EDM" -> if (hz < 180) 1.0f else if (hz > 7000) 0.35f else 0.1f
                        "Slow Bass", "House", "Techno", "Trance" -> if (hz < 250) 1.0f else 0.15f
                        "Dangdut Koplo" -> if (hz in 800..4000) 0.45f else if (hz < 180) 0.55f else 0.1f
                        else -> if (hz in 250..5000) 0.15f else 0.0f
                    }
                    val db = (amount / 100f) * genreBoost * 600f
                    val level = (db.toInt() * 10).coerceIn(range[0].toInt(), range[1].toInt()).toShort()
                    eq.setBandLevel(band.toShort(), level)
                }
            }
        } catch (_: Exception) {}
    }

    LaunchedEffect(isPlaying, songUri) {
        while (isPlaying && songUri != null) {
            try { position = player.currentPosition } catch (_: Exception) {}
            delay(250)
        }
    }

    fun togglePlayback() {
        try {
            if (songUri == null) {
                status = "Import an audio file first"
            } else if (player.isPlaying) {
                player.pause()
                isPlaying = false
            } else {
                player.start()
                isPlaying = true
                status = "Playing original audio preview"
            }
        } catch (_: Exception) { status = "Audio is still loading" }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("AI DJ REMIX", color = Gold, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp)
                Text("STUDIO  •  MUSIC PRODUCTION", color = Muted, fontSize = 10.sp, letterSpacing = 1.5.sp)
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("NOW PLAYING", color = Gold, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Default.GraphicEq, contentDescription = null, tint = Gold)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(62.dp).clip(RoundedCornerShape(16.dp)).background(
                        Brush.linearGradient(listOf(Color(0xFF51432A), Color(0xFF24283A)))
                    ), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Album, contentDescription = null, tint = Gold, modifier = Modifier.size(36.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(songName, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (songUri == null) "Import audio to begin" else "Local audio • Preview", color = Muted, fontSize = 12.sp)
                    }
                    IconButton(onClick = { picker.launch(arrayOf("audio/*")) }) {
                        Icon(Icons.Default.FileUpload, contentDescription = "Import audio", tint = Gold)
                    }
                }
                WaveformBars()
                Slider(
                    value = if (duration > 0) position.toFloat().coerceIn(0f, duration.toFloat()) else 0f,
                    onValueChange = { position = it.toInt() },
                    onValueChangeFinished = { try { if (duration > 0) player.seekTo(position) } catch (_: Exception) {} },
                    valueRange = 0f..(duration.coerceAtLeast(1)).toFloat(),
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatTime(position), color = Muted, fontSize = 11.sp)
                    Text(formatTime(duration), color = Muted, fontSize = 11.sp)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { try { player.seekTo((position - 10000).coerceAtLeast(0)) } catch (_: Exception) {} }) {
                        Icon(Icons.Default.Replay10, contentDescription = "Back 10 seconds", tint = Color.White)
                    }
                    FilledIconButton(
                        onClick = { togglePlayback() },
                        modifier = Modifier.size(58.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Gold, contentColor = Ink)
                    ) {
                        Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = "Play or pause", modifier = Modifier.size(32.dp))
                    }
                    IconButton(onClick = { try { player.seekTo((position + 10000).coerceAtMost(duration)) } catch (_: Exception) {} }) {
                        Icon(Icons.Default.Forward10, contentDescription = "Forward 10 seconds", tint = Color.White)
                    }
                }
                Text(status, color = Muted, fontSize = 11.sp)
            }
        }


        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("TWO-TRACK AUTO DJ MIX", color = Gold, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text("TRACK A • ${if (songUri == null) "Belum diimpor" else songName}", color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("TRACK B • $trackBName", color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                OutlinedButton(onClick = { trackBPicker.launch(arrayOf("audio/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.QueueMusic, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("IMPORT TRACK B")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("BPM TRACK B", color = Muted, fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    Text(trackBBpm.toInt().toString(), color = Gold, fontWeight = FontWeight.Bold)
                }
                Slider(value = trackBBpm, onValueChange = { trackBBpm = it }, valueRange = 70f..180f, colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("OUTPUT SAMPLE RATE", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(44100, 48000, 96000).forEach { rate ->
                        FilterChip(
                            selected = outputSampleRate == rate,
                            onClick = { outputSampleRate = rate },
                            label = { Text(if (rate == 44100) "44.1 kHz" else if (rate == 48000) "48 kHz" else "96 kHz") },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Gold, selectedLabelColor = Ink)
                        )
                    }
                }
                Text("CROSSFADE", color = Muted, fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    Text("$transitionBars bars", color = Gold, fontWeight = FontWeight.Bold)
                }
                Slider(value = transitionBars.toFloat(), onValueChange = { transitionBars = it.toInt().coerceIn(1, 16) }, valueRange = 1f..16f, steps = 14, colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold))
                Button(
                    enabled = !isExporting,
                    onClick = { if (songUri == null || trackBUri == null) dualMixStatus = "Impor Track A dan Track B terlebih dahulu." else dualMixExportPicker.launch("AI-DJ-TWO-TRACK-MIX.wav") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (isExporting) "PROCESSING…" else "CREATE AUTO DJ MIX")
                }
                Text(dualMixStatus, color = Muted, fontSize = 10.sp)
                Divider(color = Panel2)
                Text("LIVE TWO-DECK MIX", color = Gold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !isExporting,
                        onClick = {
                            val current = liveDjPlayer
                            if (current != null) {
                                try {
                                    if (current.isPlaying) {
                                        current.pause()
                                        liveDjStatus = "Live mix dijeda."
                                    } else {
                                        current.play()
                                        liveDjStatus = "Live mix berjalan • kedua deck aktif."
                                    }
                                } catch (e: Exception) { liveDjStatus = "Live mix gagal: ${e.message ?: "audio tidak siap"}" }
                            } else {
                                val first = songUri
                                val second = trackBUri
                                if (first != null && second != null) scope.launch {
                                    liveDjStatus = "Menyiapkan dua deck audio…"
                                    var candidate: LiveDualTrackPlayer? = null
                                    try {
                                        val engine = withContext(Dispatchers.IO) {
                                            LiveDualTrackPlayer(context, first, second).also { it.prepare() }
                                        }
                                        candidate = engine
                                        try { if (player.isPlaying) player.pause() } catch (_: Exception) {}
                                        isPlaying = false
                                        engine.applyCrossfade(liveDjCrossfade)
                                        engine.play()
                                        liveDjPlayer = engine
                                        liveDjStatus = "Live mix berjalan • crossfader aktif."
                                    } catch (e: Exception) {
                                        try { candidate?.release() } catch (_: Exception) {}
                                        liveDjPlayer = null
                                        liveDjStatus = "Live mix gagal: ${e.message ?: "format audio tidak didukung"}"
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
                    ) {
                        Icon(if (liveDjPlayer?.isPlaying == true) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (liveDjPlayer?.isPlaying == true) "PAUSE LIVE" else "PLAY LIVE MIX")
                    }
                    OutlinedButton(
                        
                        onClick = {
                            liveDjPlayer?.stop()
                            liveDjPlayer?.release()
                            liveDjPlayer = null
                            liveDjStatus = "Live mix dihentikan dan deck di-reset."
                        }
                    ) { Text("STOP", color = Gold) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("LIVE CROSSFADER", color = Muted, fontSize = 10.sp)
                    Spacer(Modifier.weight(1f))
                    Text("A ${(100 - liveDjCrossfade * 100).toInt()}%  /  B ${(liveDjCrossfade * 100).toInt()}%", color = Gold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = liveDjCrossfade,
                    onValueChange = { value ->
                        liveDjCrossfade = value
                        liveDjPlayer?.applyCrossfade(value)
                    },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Text(liveDjStatus, color = Muted, fontSize = 10.sp)
                Text("Live crossfader memakai equal-power gain dan mengubah volume kedua deck secara langsung. Pengaturan ini adalah preview real-time; ekspor WAV tetap memakai Auto DJ Mix offline.", color = Muted, fontSize = 10.sp)
                Text("Audio kedua lagu didekode ke PCM stereo 44,1 kHz; BPM diselaraskan dengan time-stretch penjaga pitch dan crossfade equal-power.", color = Muted, fontSize = 10.sp)
            }
        }

        Text("CHOOSE YOUR WORKFLOW", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ModeCard("AUTO REMIX", "AI arrangement", Icons.Default.AutoAwesome, selectedMode == "AUTO REMIX", Modifier.weight(1f)) { selectedMode = "AUTO REMIX" }
            ModeCard("MANUAL REMIX", "Your controls", Icons.Default.Tune, selectedMode == "MANUAL REMIX", Modifier.weight(1f)) { selectedMode = "MANUAL REMIX" }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (selectedMode == "AUTO REMIX") "AUTO REMIX SETUP" else "MANUAL MIXER", color = Gold, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text("TARGET GENRE", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                val genres = listOf("DJ Remix", "Funkot", "Breakbeat", "Slow Bass", "House", "EDM", "Techno", "Trance", "Dangdut Koplo", "Lo-fi")
                FlowGenreGrid(genres, selectedGenre) { selectedGenre = it }
                Button(
                    onClick = {
                        val profile = GenreArrangementProfile.forGenre(selectedGenre)
                        bpm = profile.targetBpm
                        beatEnabled = profile.beatEnabled
                        beatStyle = profile.beatStyle
                        beatLevel = profile.beatLevel * 100f
                        mixerVolumes = profile.stemGains
                        mixerMutes = listOf(false, false, false, false)
                        mixerSolo = -1
                        eqLowDb = profile.eqLowDb
                        eqMidDb = profile.eqMidDb
                        eqHighDb = profile.eqHighDb
                        filterMode = profile.filterMode
                        filterDepth = profile.filterDepth * 100f
                        echoMode = profile.echoMode
                        echoDepth = profile.echoDepth * 100f
                        performanceMode = profile.performanceMode
                        performanceAmount = profile.performanceAmount * 100f
                        compressorAmount = profile.compressorAmount
                        limiterCeilingDb = profile.limiterCeilingDb
                        outputGainDb = profile.outputGainDb
                        mixerPlayer?.updateMix(mixerVolumes, mixerMutes, mixerSolo, mixerMasterVolume, mixerLimiterEnabled, sourceBpm, bpm)
                        mixerPlayer?.updateBeat(beatEnabled, beatStyle, beatLevel / 100f)
                        mixerPlayer?.updateEqualizer(eqLowDb, eqMidDb, eqHighDb)
                        mixerPlayer?.updateFilter(filterMode, filterDepth / 100f)
                        mixerPlayer?.updateEcho(echoMode, echoDepth / 100f)
                        mixerPlayer?.updatePerformance(performanceMode, performanceAmount / 100f)
                        mixerPlayer?.updateMastering(compressorAmount, limiterCeilingDb, outputGainDb)
                        mixerStatus = "Preset ${profile.name} diterapkan. Sesuaikan kontrol manual bila diperlukan."
                        presetFeedback = "✓ Preset ${profile.name} aktif • BPM ${profile.targetBpm.toInt()} • Beat ${if (profile.beatEnabled) "ON" else "OFF"} • EQ, filter, echo, dan mastering diperbarui."
                        status = "Preset ${profile.name} berhasil diterapkan."
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("TERAPKAN PRESET GENRE")
                }
                Text(presetFeedback, color = Gold, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text("Preset mengatur beat sintetis, BPM target, level 4 stem, EQ, filter, efek, dan mastering. Ini bukan AI yang mengganti instrumen asli secara neural.", color = Muted, fontSize = 10.sp)
                Text("ARRANGEMENT: " + DjArrangementTimeline.forGenre(selectedGenre).joinToString("  •  ") { it.name }, color = Gold, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("BPM", color = Color.White, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text(bpm.toInt().toString(), color = Gold, fontWeight = FontWeight.Bold)
                }
                Slider(value = bpm, onValueChange = { bpm = it }, valueRange = 70f..180f, colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold))
                if (selectedMode == "MANUAL REMIX") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Effect intensity", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        Text("${intensity.toInt()}%", color = Gold, fontWeight = FontWeight.Bold)
                    }
                    Slider(value = intensity, onValueChange = { intensity = it }, valueRange = 0f..100f, colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold))
                    Text("Live preview effects: device EQ, bass boost and stereo virtualizer. Export processing and vocal separation are not included yet.", color = Muted, fontSize = 11.sp)
                } else {
                    Text("Auto Remix applies the selected genre profile and tonal processing, then renders a WAV file. Neural instrument replacement and automatic vocal/drum separation are separate features; use SCNet Stem Separation for 4-stem processing.", color = Muted, fontSize = 11.sp)
                }
                Button(
                    enabled = songUri != null && !isRenderingPreview && !isExporting,
                    onClick = {
                        val source = songUri
                        if (source == null) {
                            status = "Impor lagu terlebih dahulu."
                        } else if (isRemixPreviewPlaying) {
                            remixPreviewPlayer?.pause()
                            isRemixPreviewPlaying = false
                            status = "Preview remix dijeda."
                        } else if (remixPreviewFile?.exists() == true && remixPreviewPlayer != null) {
                            try {
                                remixPreviewPlayer?.start()
                                isRemixPreviewPlaying = true
                                status = "Memutar preview hasil remix."
                            } catch (_: Exception) {
                                status = "Preview belum siap. Tekan Preview Remix lagi."
                            }
                        } else {
                            scope.launch {
                                isRenderingPreview = true
                                status = "Membuat preview remix…"
                                try {
                                    try { player.pause(); isPlaying = false } catch (_: Exception) {}
                                    try { remixPreviewPlayer?.release() } catch (_: Exception) {}
                                    remixPreviewFile?.delete()
                                    val rendered = File.createTempFile("aidj_remix_preview_", ".wav", context.cacheDir)
                                    AudioRemixProcessor.exportWav(context, source, null, selectedGenre, intensity.toInt(), outputSampleRate, rendered)
                                    val preview = MediaPlayer()
                                    remixPreviewPlayer = preview
                                    remixPreviewFile = rendered
                                    preview.setDataSource(rendered.absolutePath)
                                    preview.setOnPreparedListener { mp ->
                                        isRenderingPreview = false
                                        mp.start()
                                        isRemixPreviewPlaying = true
                                        status = "Memutar preview remix • $selectedGenre."
                                    }
                                    preview.setOnCompletionListener {
                                        isRemixPreviewPlaying = false
                                        status = "Preview selesai. Anda dapat mengubah genre atau mengekspor MP3."
                                    }
                                    preview.setOnErrorListener { _, _, _ ->
                                        isRenderingPreview = false
                                        isRemixPreviewPlaying = false
                                        status = "Preview gagal diputar."
                                        true
                                    }
                                    preview.prepareAsync()
                                } catch (e: Exception) {
                                    isRenderingPreview = false
                                    status = "Preview gagal: ${e.message ?: "audio tidak didukung"}"
                                    remixPreviewFile?.delete()
                                    remixPreviewFile = null
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Panel2, contentColor = Gold)
                ) {
                    Icon(if (isRemixPreviewPlaying) Icons.Default.Pause else Icons.Default.Headphones, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (isRenderingPreview) "RENDERING PREVIEW…" else if (isRemixPreviewPlaying) "PAUSE REMIX PREVIEW" else "PREVIEW REMIX", fontWeight = FontWeight.ExtraBold)
                }
                Button(
                    enabled = songUri != null && !isExporting && !isRenderingPreview,
                    onClick = {
                        if (songUri == null) status = "Import a song before exporting"
                        else if (isExporting) status = "Export is already running"
                        else exportPicker.launch("AI-DJ-${selectedMode.replace(" ", "-")}-${selectedGenre.replace(" ", "-")}.mp3")
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
                ) {
                    Icon(Icons.Default.SaveAlt, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (isExporting) "EXPORTING MP3…" else "EXPORT REMIX • MP3", fontWeight = FontWeight.ExtraBold)
                }
                Text("Preview dirender ke file sementara dan tidak disimpan. Export membuat file MP3. Jika sample rate proyek 96 kHz, file MP3 akhir dikonversi ke 48 kHz.", color = Muted, fontSize = 10.sp)
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.GraphicEq, tint = Gold, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("VOCAL & STEM SEPARATION", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Text("SCNet • Model lokal • sekitar 52 MB • lisensi MIT", color = Color.White, fontSize = 12.sp)
                Text(modelStatus, color = Muted, fontSize = 11.sp)
                if (modelBusy) {
                    LinearProgressIndicator(progress = { modelProgress / 100f }, modifier = Modifier.fillMaxWidth(), color = Gold, trackColor = Panel2)
                }
                Button(
                    enabled = !modelBusy,
                    onClick = {
                        scope.launch {
                            modelBusy = true
                            try {
                                if (!StemModelManager.isDownloaded(context)) {
                                    modelProgress = 0
                                    modelStatus = "Mengunduh model pemisah musik…"
                                    StemModelManager.download(context) { value -> modelProgress = value }
                                }
                                stemModelReady = true
                                modelProgress = 100
                                modelStatus = StemModelManager.verifyRuntime(context)
                            } catch (e: Exception) {
                                modelStatus = "Model belum siap: ${e.message ?: "periksa koneksi dan ruang penyimpanan"}"
                                stemModelReady = StemModelManager.isDownloaded(context)
                            } finally { modelBusy = false }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (modelBusy) "MENYIAPKAN MODEL…" else if (stemModelReady) "PERIKSA MODEL AI" else "UNDUH MODEL AI (52 MB)")
                }
                if (isSeparating) {
                    LinearProgressIndicator(progress = { separationProgress / 100f }, modifier = Modifier.fillMaxWidth(), color = Gold, trackColor = Panel2)
                    Text("$separationProgress% selesai", color = Gold, fontSize = 11.sp)
                    OutlinedButton(onClick = { separationJob?.cancel() }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Close, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("BATALKAN PEMISAHAN")
                    }
                } else {
                    Button(
                        enabled = !modelBusy,
                        onClick = { if (songUri == null) modelStatus = "Impor lagu terlebih dahulu." else if (!stemModelReady) modelStatus = "Unduh model AI terlebih dahulu." else stemZipPicker.launch("AI-DJ-SCNet-Stems-Preview.zip") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Panel2, contentColor = Gold)
                    ) {
                        Icon(Icons.Default.GraphicEq, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("PISAHKAN SELURUH LAGU")
                    }
                }
                Text(
                    "Urutan file ZIP: drums, bass, other-instruments, vocals (mengikuti urutan keluaran model SCNet resmi). Audio multi-sample-rate dikonversi otomatis ke 44.1 kHz; pemrosesan memakai segmen 7,8 detik dengan crossfade 1 detik. Perlu ruang penyimpanan sementara yang cukup.",
                    color = Muted, fontSize = 10.sp
                )
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Tune, tint = Gold, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("4-STEM DJ MIXER", color = Gold, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    Text(if (mixerFiles != null) "READY" else "LOCKED", color = if (mixerFiles != null) Gold else Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Text(mixerStatus, color = Muted, fontSize = 11.sp)
                val stemLabels = listOf("DRUMS", "BASS", "OTHER", "VOCALS")
                stemLabels.forEachIndexed { index, label ->
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            Spacer(Modifier.weight(1f))
                            Text("${(mixerVolumes[index] * 100).toInt()}%", color = Gold, fontSize = 11.sp)
                            TextButton(
                                enabled = true,
                                onClick = {
                                    mixerSolo = if (mixerSolo == index) -1 else index
                                    mixerPlayer?.updateMix(mixerVolumes, mixerMutes, mixerSolo, mixerMasterVolume, mixerLimiterEnabled, sourceBpm, bpm)
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) { Text(if (mixerSolo == index) "SOLO ON" else "SOLO", color = if (mixerSolo == index) Gold else Muted, fontSize = 10.sp) }
                            TextButton(
                                enabled = true,
                                onClick = {
                                    mixerMutes = mixerMutes.toMutableList().also { it[index] = !it[index] }
                                    mixerPlayer?.updateMix(mixerVolumes, mixerMutes, mixerSolo, mixerMasterVolume, mixerLimiterEnabled, sourceBpm, bpm)
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) { Text(if (mixerMutes[index]) "MUTED" else "MUTE", color = if (mixerMutes[index]) Color(0xFFFF7777) else Muted, fontSize = 10.sp) }
                        }
                        Slider(
                            enabled = true,
                            value = mixerVolumes[index],
                            onValueChange = { value ->
                                mixerVolumes = mixerVolumes.toMutableList().also { it[index] = value }
                                mixerPlayer?.updateMix(mixerVolumes, mixerMutes, mixerSolo, mixerMasterVolume, mixerLimiterEnabled, sourceBpm, bpm)
                            },
                            valueRange = 0f..1f,
                            colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                        )
                    }
                }
                Text("TEMPO / BPM MATCH", color = Gold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Source BPM (lagu asli)", color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${sourceBpm.toInt()} BPM", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Slider(
                    enabled = true,
                    value = sourceBpm,
                    onValueChange = { value ->
                        sourceBpm = value
                        mixerPlayer?.updateMix(mixerVolumes, mixerMutes, mixerSolo, mixerMasterVolume, mixerLimiterEnabled, sourceBpm, bpm)
                    },
                    valueRange = 70f..180f,
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        enabled = !isDetectingBpm,
                        onClick = {
                            val drumStem = mixerFiles?.firstOrNull()
                            if (drumStem == null) {
                                bpmDetectionStatus = "Pisahkan lagu terlebih dahulu untuk mendeteksi BPM."
                            } else {
                                scope.launch(Dispatchers.Default) {
                                    isDetectingBpm = true
                                    bpmDetectionStatus = "Menganalisis ketukan dari stem drum…"
                                    try {
                                        val result = AutomaticBpmDetector.detect(drumStem)
                                        sourceBpm = result.bpm
                                        mixerPlayer?.updateMix(mixerVolumes, mixerMutes, mixerSolo, mixerMasterVolume, mixerLimiterEnabled, result.bpm, bpm)
                                        bpmDetectionStatus = "Perkiraan " + result.bpm.toInt() + " BPM • keyakinan " + (result.confidence * 100).toInt() + "%"
                                    } catch (e: Exception) {
                                        bpmDetectionStatus = "Deteksi gagal: " + (e.message ?: "coba lagu lain")
                                    } finally {
                                        isDetectingBpm = false
                                    }
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
                    ) {
                        Text(if (isDetectingBpm) "MENGANALISIS…" else "DETECT BPM")
                    }
                    Text(bpmDetectionStatus, color = Muted, fontSize = 10.sp, modifier = Modifier.weight(1f))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Target BPM", color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${bpm.toInt()} BPM", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Slider(
                    enabled = true,
                    value = bpm,
                    onValueChange = { value ->
                        bpm = value
                        mixerPlayer?.updateMix(mixerVolumes, mixerMutes, mixerSolo, mixerMasterVolume, mixerLimiterEnabled, sourceBpm, bpm)
                    },
                    valueRange = 70f..180f,
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Text("Tempo ratio ${(bpm / sourceBpm).let { String.format(Locale.US, "%.2f", it) }}× • mengubah kecepatan dan pitch bersama-sama. Masukkan BPM asli dengan benar agar ketukan selaras.", color = Muted, fontSize = 10.sp)
                Text("DJ BEAT ENGINE", color = Gold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Tambahkan beat sintetis", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text("Kick, snare, dan hi-hat mengikuti Target BPM.", color = Muted, fontSize = 10.sp)
                    }
                    Switch(
                        checked = beatEnabled,
                        onCheckedChange = { enabled ->
                            beatEnabled = enabled
                            mixerPlayer?.updateBeat(beatEnabled, beatStyle, beatLevel / 100f)
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Ink, checkedTrackColor = Gold)
                    )
                }
                Text("BEAT PATTERN", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                FlowGenreGrid(listOf("Basic", "Funkot", "Breakbeat", "House"), beatStyle) { style ->
                    beatStyle = style
                    mixerPlayer?.updateBeat(beatEnabled, beatStyle, beatLevel / 100f)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Beat level", color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${beatLevel.toInt()}%", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Slider(
                    enabled = true,
                    value = beatLevel,
                    onValueChange = { value ->
                        beatLevel = value
                        mixerPlayer?.updateBeat(beatEnabled, beatStyle, beatLevel / 100f)
                    },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Text("Beat dibuat secara sintetis di perangkat, bukan sampel lagu. Ini lapisan iringan dasar; belum mengganti aransemen asli menjadi genre penuh.", color = Muted, fontSize = 10.sp)
                Text("DJ PERFORMANCE EFFECTS", color = Gold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text("Pilih efek ritmis. Perubahan berlaku langsung saat preview dan ikut diekspor ke WAV.", color = Muted, fontSize = 10.sp)
                FlowGenreGrid(listOf("Off", "Beat Repeat", "Stutter", "Beat Roll"), performanceMode) { mode ->
                    performanceMode = mode
                    mixerPlayer?.updatePerformance(performanceMode, performanceAmount / 100f)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Effect depth", color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${performanceAmount.toInt()}%", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Slider(
                    enabled = performanceMode != "Off",
                    value = performanceAmount,
                    onValueChange = { value ->
                        performanceAmount = value
                        mixerPlayer?.updatePerformance(performanceMode, performanceAmount / 100f)
                    },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Text("Beat Repeat mengulang pulsa pada ketukan terakhir setiap bar; Stutter memberi potongan ritmis sepanjang lagu; Beat Roll mempercepat pulsa pada akhir bar. Ini efek gating sederhana, bukan sampler loop audio penuh.", color = Muted, fontSize = 10.sp)
                Text("DJ FILTER & TRANSITIONS", color = Gold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text("Filter dan transisi diterapkan pada preview mixer serta WAV hasil ekspor.", color = Muted, fontSize = 10.sp)
                FlowGenreGrid(listOf("Off", "Low-pass", "High-pass", "Filter Sweep", "Fade In", "Fade Out"), filterMode) { mode ->
                    filterMode = mode
                    mixerPlayer?.updateFilter(filterMode, filterDepth / 100f)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Filter / transition depth", color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${filterDepth.toInt()}%", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Slider(
                    enabled = filterMode != "Off",
                    value = filterDepth,
                    onValueChange = { value ->
                        filterDepth = value
                        mixerPlayer?.updateFilter(filterMode, filterDepth / 100f)
                    },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Text("Low-pass mengurangi frekuensi tinggi; High-pass menipiskan bass; Filter Sweep mengubah cutoff secara ritmis. Fade In / Fade Out membentuk transisi pada awal / akhir lagu.", color = Muted, fontSize = 10.sp)
                Text("DJ ECHO, DELAY & REVERB", color = Gold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text("Echo mengikuti BPM; Reverb memberi karakter ruang pada suara.", color = Muted, fontSize = 10.sp)
                FlowGenreGrid(listOf("Off", "Echo 1/4", "Echo 1/2", "Echo 1/1", "Reverb Room", "Reverb Hall"), echoMode) { mode ->
                    echoMode = mode
                    mixerPlayer?.updateEcho(echoMode, echoDepth / 100f)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Echo / Reverb depth", color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${echoDepth.toInt()}%", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Slider(
                    enabled = echoMode != "Off",
                    value = echoDepth,
                    onValueChange = { value ->
                        echoDepth = value
                        mixerPlayer?.updateEcho(echoMode, echoDepth / 100f)
                    },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Text("Echo 1/4 = 1 ketukan, 1/2 = 2 ketukan, 1/1 = 4 ketukan. Reverb Room dan Hall memakai gema pendek berulang untuk simulasi ruang.", color = Muted, fontSize = 10.sp)
                Text("DJ 3-BAND EQUALIZER", color = Gold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text("Atur karakter tonal Low, Mid, dan High. Berlaku langsung pada preview mixer dan WAV export.", color = Muted, fontSize = 10.sp)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("LOW • 180 Hz", color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${if (eqLowDb > 0f) "+" else ""}${eqLowDb.toInt()} dB", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Slider(
                    enabled = true,
                    value = eqLowDb,
                    onValueChange = { value ->
                        eqLowDb = value
                        mixerPlayer?.updateEqualizer(eqLowDb, eqMidDb, eqHighDb)
                    },
                    valueRange = -12f..12f,
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("MID • 3.2 kHz", color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${if (eqMidDb > 0f) "+" else ""}${eqMidDb.toInt()} dB", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Slider(
                    enabled = true,
                    value = eqMidDb,
                    onValueChange = { value ->
                        eqMidDb = value
                        mixerPlayer?.updateEqualizer(eqLowDb, eqMidDb, eqHighDb)
                    },
                    valueRange = -12f..12f,
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("HIGH • Air", color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${if (eqHighDb > 0f) "+" else ""}${eqHighDb.toInt()} dB", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Slider(
                    enabled = true,
                    value = eqHighDb,
                    onValueChange = { value ->
                        eqHighDb = value
                        mixerPlayer?.updateEqualizer(eqLowDb, eqMidDb, eqHighDb)
                    },
                    valueRange = -12f..12f,
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Text("Range ±12 dB. Ini equalizer 3-band sederhana; bukan EQ parametrik multi-band studio.", color = Muted, fontSize = 10.sp)

                Text("MASTER OUTPUT", color = Gold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Master volume", color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${(mixerMasterVolume * 100).toInt()}%", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Slider(
                    enabled = true,
                    value = mixerMasterVolume,
                    onValueChange = { value ->
                        mixerMasterVolume = value
                        mixerPlayer?.updateMix(mixerVolumes, mixerMutes, mixerSolo, mixerMasterVolume, mixerLimiterEnabled, sourceBpm, bpm)
                    },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Master peak limiter", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text("Membatasi puncak sinyal agar tidak melewati batas digital.", color = Muted, fontSize = 10.sp)
                    }
                    Switch(
                        checked = mixerLimiterEnabled,
                        onCheckedChange = { enabled ->
                            mixerLimiterEnabled = enabled
                            mixerPlayer?.updateMix(mixerVolumes, mixerMutes, mixerSolo, mixerMasterVolume, mixerLimiterEnabled, sourceBpm, bpm)
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Ink, checkedTrackColor = Gold)
                    )
                }
                Text("DJ MASTERING • DYNAMICS", color = Gold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text("Compressor merapikan dinamika; limiter menjaga puncak; output gain mengatur level akhir.", color = Muted, fontSize = 10.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Compressor amount", color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${compressorAmount.toInt()}%", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Slider(
                    enabled = true,
                    value = compressorAmount,
                    onValueChange = { value ->
                        compressorAmount = value
                        mixerPlayer?.updateMastering(compressorAmount, limiterCeilingDb, outputGainDb)
                    },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Limiter ceiling", color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${limiterCeilingDb.toInt()} dBFS", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Slider(
                    enabled = mixerLimiterEnabled,
                    value = limiterCeilingDb,
                    onValueChange = { value ->
                        limiterCeilingDb = value
                        mixerPlayer?.updateMastering(compressorAmount, limiterCeilingDb, outputGainDb)
                    },
                    valueRange = -6f..-1f,
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Output gain", color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${if (outputGainDb > 0f) "+" else ""}${outputGainDb.toInt()} dB", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Slider(
                    enabled = true,
                    value = outputGainDb,
                    onValueChange = { value ->
                        outputGainDb = value
                        mixerPlayer?.updateMastering(compressorAmount, limiterCeilingDb, outputGainDb)
                    },
                    valueRange = -6f..6f,
                    colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Panel2)
                )
                Text("Pemrosesan dinamika lokal. Ini bukan pengukuran LUFS terintegrasi atau mastering otomatis berbasis genre.", color = Muted, fontSize = 10.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        enabled = true,
                        onClick = {
                            if (mixerPlaying) {
                                mixerPlayer?.stop()
                                mixerPlayer = null
                                mixerPlaying = false
                                mixerStatus = "Preview mixer dihentikan."
                            } else {
                                try {
                                    val files = mixerFiles ?: error("Stem belum tersedia.")
                                    val engine = StemMixerPlayer()
                                    mixerPlayer = engine
                                    engine.start(files, mixerVolumes, mixerMutes, mixerSolo, mixerMasterVolume, mixerLimiterEnabled, sourceBpm, bpm, beatEnabled, beatStyle, beatLevel / 100f, performanceMode, performanceAmount / 100f, filterMode, filterDepth / 100f, echoMode, echoDepth / 100f, eqLowDb, eqMidDb, eqHighDb, compressorAmount, limiterCeilingDb, outputGainDb, selectedGenre) {
                                        Handler(Looper.getMainLooper()).post {
                                            mixerPlaying = false
                                            if (mixerStatus.startsWith("Memutar")) mixerStatus = "Preview selesai."
                                        }
                                    }
                                    mixerPlaying = true
                                    mixerStatus = "Memutar gabungan stem • kontrol berlaku langsung."
                                } catch (e: Exception) {
                                    mixerStatus = "Mixer gagal: ${e.message ?: "audio tidak tersedia"}"
                                    mixerPlaying = false
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)
                    ) {
                        Icon(if (mixerPlaying) Icons.Default.Stop else Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (mixerPlaying) "STOP MIX" else "PLAY MIX")
                    }
                    OutlinedButton(
                        enabled = true,
                        onClick = {
                            mixerVolumes = listOf(0.85f, 0.85f, 0.85f, 0.85f)
                            mixerMutes = listOf(false, false, false, false)
                            mixerSolo = -1
                            mixerMasterVolume = 0.90f
                            mixerLimiterEnabled = true
                            mixerPlayer?.updateMix(mixerVolumes, mixerMutes, mixerSolo, mixerMasterVolume, mixerLimiterEnabled, sourceBpm, bpm)
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("RESET MIX", color = Gold) }
                }
                Button(
                    enabled = !isExporting,
                    onClick = { if (mixerFiles == null) mixerStatus = "Pisahkan lagu terlebih dahulu agar 4 stem tersedia." else stemMixExportPicker.launch("AI-DJ-${selectedGenre.replace(" ", "-")}-MIX.wav") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Panel2, contentColor = Gold)
                ) {
                    Icon(Icons.Default.SaveAlt, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (isExporting) "EXPORTING MIX…" else "EXPORT CURRENT MIX TO WAV")
                }
                Text("Preview dan ekspor mixer memakai tempo ratio yang dipilih. Algoritma speed-resample mengubah pitch bersama tempo; time-stretch menjaga pitch belum tersedia.", color = Muted, fontSize = 10.sp)
            }
        }

        Text("AI DJ REMIX STUDIO  •  LOCAL-FIRST", color = Color(0xFF687083), fontSize = 9.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

@Composable
private fun ModeCard(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Card(
        modifier = modifier.height(112.dp).clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = if (selected) Color(0xFF332D20) else Panel),
        border = if (selected) androidx.compose.foundation.BorderStroke(1.dp, Gold) else null,
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(Modifier.fillMaxSize().padding(13.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Icon(icon, contentDescription = null, tint = Gold, modifier = Modifier.size(25.dp))
            Column {
                Text(title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                Text(subtitle, color = Muted, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun FlowGenreGrid(items: List<String>, selected: String, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        items.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                row.forEach { item ->
                    val active = item == selected
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                            .background(if (active) Color(0xFF3B3321) else Panel2)
                            .clickable { onSelect(item) }.padding(vertical = 10.dp, horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(item, color = if (active) Gold else Color(0xFFD3D7E1), fontSize = 10.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun WaveformBars() {
    val heights = listOf(12, 23, 17, 31, 21, 38, 25, 16, 33, 24, 40, 19, 29, 15, 35, 22, 12, 30, 19, 38, 24, 14, 27, 18, 34, 21, 12, 29, 17, 36, 23, 14, 31, 19, 27, 13, 35, 22, 16, 30)
    Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        heights.forEachIndexed { index, h ->
            Box(Modifier.weight(1f).height(h.dp).clip(CircleShape).background(if (index < 12) Gold else Color(0xFF555D70)))
        }
    }
}

@Composable
private fun SmallTool(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(13.dp)).background(Panel).padding(vertical = 13.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Icon(icon, contentDescription = null, tint = Gold)
        Text(label, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
    }
}

private fun formatTime(ms: Int): String {
    val seconds = (ms.coerceAtLeast(0) / 1000)
    return String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)
}
