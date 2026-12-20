package com.sipun.youtubedl_demo

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import coil3.compose.AsyncImage
import com.sipun.aria2c.Aria2c
import com.sipun.ffmpeg.FFmpeg
import com.sipun.youtubedl_android.YoutubeDL
import com.sipun.youtubedl_android.YoutubeDLRequest
import com.sipun.youtubedl_android.mapper.VideoFormat
import com.sipun.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale

private const val OUTPUT_FOLDER_NAME = "RyooConverter"
private const val OUTPUT_DISPLAY_PATH = "Downloads/RyooConverter"

private val Bg = Color(0xFF0E0D16)
private val Panel = Color(0xFF1A1728)
private val PanelBorder = Color(0xFF3A3158)
private val RyoBlue = Color(0xFF7B9CFF)
private val LavenderAccent = Color(0xFFC09BFF)
private val Muted = Color(0xFFB9B3CC)
private val Green = Color(0xFF69D98A)

private fun sanitizeStatusLine(rawLine: String, audioOnly: Boolean): String {
    val trimmed = rawLine.trim()
    if (trimmed.isEmpty()) {
        return if (audioOnly) "Menyiapkan MP3..." else "Menyiapkan video..."
    }
    val lower = trimmed.lowercase(Locale.ROOT)
    val pctMatch = Regex("""(\d{1,3}(?:\.\d+)?)\s*%""").find(trimmed)
    val pctText = pctMatch?.groupValues?.getOrNull(1)?.let { "${it.substringBefore('.')}%" }

    return when {
        lower.contains("extractaudio") || lower.contains("ffmpeg") || lower.contains("destination:") ->
            "Mengonversi ke MP3..."
        lower.contains("cookies") || lower.contains("cache") || lower.contains("/data/user/") ->
            if (audioOnly) "Mengunduh audio..." else "Mengunduh video..."
        pctText != null ->
            if (audioOnly) "Mengunduh audio ($pctText)" else "Mengunduh video ($pctText)"
        else ->
            if (audioOnly) "Memproses audio..." else "Memproses video..."
    }
}

class MainActivity : ComponentActivity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var storagePermissionLauncher: ActivityResultLauncher<String>
    private lateinit var notificationPermissionLauncher: ActivityResultLauncher<String>
    private val notificationManager by lazy { getSystemService(NotificationManager::class.java) }
    private val notificationId = 4107
    private val notificationChannelId = "ryoo_download_status"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        storagePermissionLauncher =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) initializeLibrary()
                else setStatus("Izin penyimpanan diperlukan di Android 9 ke bawah untuk menyimpan file.")
            }
        notificationPermissionLauncher =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.createNotificationChannel(
                NotificationChannel(
                    notificationChannelId,
                    "Status Ryoo Converter",
                    NotificationManager.IMPORTANCE_LOW
                ).apply { description = "Status unduhan aktif dan selesai di Ryoo Converter" }
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = LavenderAccent,
                    onPrimary = Color(0xFF171224),
                    background = Bg,
                    surface = Panel,
                    onSurface = Color(0xFFF4F1FC),
                    secondary = RyoBlue
                )
            ) {
                Surface(Modifier.fillMaxSize(), color = Bg) {
                    RyooConverterScreen(
                        onInitialize = { onReady, onError ->
                            readyCallback = onReady
                            errorCallback = onError
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                                ContextCompat.checkSelfPermission(
                                    this,
                                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                                ) != PackageManager.PERMISSION_GRANTED
                            ) storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            else initializeLibrary()
                        },
                        onInfo = { url, done, failed ->
                            lifecycleScope.launch {
                                try {
                                    val info = withContext(Dispatchers.IO) { YoutubeDL.getInfo(url) }
                                    done(info)
                                } catch (e: Exception) {
                                    failed(e.message ?: "Gagal mengambil info video")
                                }
                            }
                        },
                        onDownload = { url, selectedFormat, audioOnly, dataBudgetMb, progress, done, failed ->
                            showDownloadNotification(
                                "Ryoo Converter",
                                if (audioOnly) "Menyiapkan MP3..." else "Menyiapkan video...",
                                0,
                                true
                            )
                            lifecycleScope.launch {
                                var staging: File? = null
                                try {
                                    staging = withContext(Dispatchers.IO) {
                                        File(cacheDir, "ryoo-staging").apply {
                                            if (exists()) deleteRecursively()
                                            if (!mkdirs()) error("Gagal membuat folder sementara")
                                        }
                                    }
                                    val request = YoutubeDLRequest(url)
                                        .addOption("-o", File(staging, "%(title)s.%(ext)s").absolutePath)
                                    if (audioOnly) {
                                        request.addOption("-f", selectedFormat?.formatId ?: "bestaudio/best")
                                            .addOption("-x")
                                            .addOption("--audio-format", "mp3")
                                            .addOption("--audio-quality", "0")
                                    } else {
                                        val budgetBytes = dataBudgetMb * 1024L * 1024L
                                        val formatOption = selectedFormat?.let { format ->
                                            val id = format.formatId
                                            if (id.isNullOrBlank()) "bestvideo*+bestaudio/best"
                                            else if (format.acodec.isNullOrBlank() || format.acodec == "none") "$id+bestaudio/best"
                                            else id
                                        } ?: "bestvideo*[filesize_approx<=${budgetBytes}]+bestaudio/best[filesize_approx<=${budgetBytes}]/bestvideo*+bestaudio/best"
                                        request.addOption("-f", formatOption)
                                            .addOption("--merge-output-format", "mp4")
                                    }
                                    request.addOption(
                                        "--external-downloader",
                                        File(applicationInfo.nativeLibraryDir, "libaria2c.so").absolutePath
                                    )
                                    withContext(Dispatchers.IO) {
                                        YoutubeDL.execute(request) { value, eta, line ->
                                            val cleanLine = sanitizeStatusLine(line, audioOnly)
                                            mainHandler.post {
                                                progress(value, eta, cleanLine)
                                                showDownloadNotification(
                                                    if (audioOnly) "Ryoo Converter • MP3" else "Ryoo Converter • Video",
                                                    cleanLine,
                                                    value.toInt().coerceIn(0, 100),
                                                    true
                                                )
                                            }
                                        }
                                    }
                                    val splitStreamPattern = Regex(
                                        """.+\.f\d+\.(mp4|webm|mkv|m4a|opus|aac)$""",
                                        RegexOption.IGNORE_CASE
                                    )
                                    val downloadedFiles = staging.listFiles()?.filter { it.isFile }.orEmpty()
                                    if (downloadedFiles.any { splitStreamPattern.matches(it.name) }) {
                                        error("FFmpeg gagal menggabungkan audio dan video.")
                                    }
                                    if (audioOnly && downloadedFiles.none { it.extension.equals("mp3", true) }) {
                                        error("Konversi MP3 tidak menghasilkan file MP3.")
                                    }
                                    val destination = withContext(Dispatchers.IO) { publishDownloads(staging) }
                                    showDownloadNotification(
                                        "Ryoo Converter",
                                        "Selesai • Tersimpan di $destination",
                                        100,
                                        false
                                    )
                                    done(destination)
                                } catch (e: Exception) {
                                    showDownloadNotification(
                                        "Ryoo Converter",
                                        "Gagal mengunduh. Coba lagi.",
                                        0,
                                        false
                                    )
                                    failed(e.message ?: "Unduhan gagal")
                                } finally {
                                    staging?.deleteRecursively()
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    private var readyCallback: (() -> Unit)? = null
    private var errorCallback: ((String) -> Unit)? = null

    private fun setStatus(message: String) {
        errorCallback?.invoke(message)
    }

    private fun showDownloadNotification(title: String, message: String, progress: Int, ongoing: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, notificationChannelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        builder
            .setSmallIcon(if (ongoing) android.R.drawable.stat_sys_download else android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(message)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
        if (ongoing) builder.setProgress(100, progress.coerceIn(0, 100), progress <= 0)
        else builder.setProgress(0, 0, false)
        notificationManager.notify(notificationId, builder.build())
    }

    private fun initializeLibrary() {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    FFmpeg.init(applicationContext)
                    Aria2c.init(applicationContext)
                    YoutubeDL.init(applicationContext)
                }
                readyCallback?.invoke()
            } catch (e: Exception) {
                errorCallback?.invoke(e.message ?: "Gagal inisialisasi mesin")
            }
        }
    }

    private fun publishDownloads(staging: File): String {
        val files = staging.listFiles()?.filter { it.isFile && it.length() > 0L }.orEmpty()
        if (files.isEmpty()) error("Proses selesai tapi file output tidak ditemukan")
        val relative = Environment.DIRECTORY_DOWNLOADS + "/$OUTPUT_FOLDER_NAME"
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val folder = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                OUTPUT_FOLDER_NAME
            )
            if (!folder.exists() && !folder.mkdirs()) error("Gagal membuat $OUTPUT_DISPLAY_PATH")
            files.forEach { src ->
                FileInputStream(src).use { input ->
                    FileOutputStream(File(folder, src.name)).use { output -> input.copyTo(output) }
                }
            }
        } else {
            files.forEach { src ->
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, src.name)
                    put(
                        MediaStore.Downloads.MIME_TYPE,
                        when (src.extension.lowercase(Locale.ROOT)) {
                            "mp4" -> "video/mp4"
                            "mp3" -> "audio/mpeg"
                            "m4a" -> "audio/mp4"
                            else -> "application/octet-stream"
                        }
                    )
                    put(MediaStore.Downloads.RELATIVE_PATH, relative)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("Gagal membuat file tujuan")
                try {
                    contentResolver.openOutputStream(uri)
                        ?.use { out -> FileInputStream(src).use { it.copyTo(out) } }
                        ?: error("Gagal membuka file tujuan")
                    contentResolver.update(
                        uri,
                        ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                        null,
                        null
                    )
                } catch (e: Exception) {
                    contentResolver.delete(uri, null, null)
                    throw e
                }
            }
        }
        return OUTPUT_DISPLAY_PATH
    }
}

private data class FormatChoice(
    val format: VideoFormat,
    val label: String,
    val detail: String,
    val size: String
)

@Composable
private fun RyooConverterScreen(
    onInitialize: ((() -> Unit), (String) -> Unit) -> Unit,
    onInfo: (String, (VideoInfo) -> Unit, (String) -> Unit) -> Unit,
    onDownload: (String, VideoFormat?, Boolean, Long, (Float, Long, String) -> Unit, (String) -> Unit, (String) -> Unit) -> Unit
) {
    var url by remember { mutableStateOf("") }
    var ready by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("Menyiapkan mesin Ryoo...") }
    var info by remember { mutableStateOf<VideoInfo?>(null) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var audioTab by remember { mutableStateOf(false) }
    var dataBudgetMb by remember { mutableStateOf("150") }
    var progress by remember { mutableStateOf(0f) }
    var eta by remember { mutableStateOf(0L) }
    var cleanStatusLine by remember { mutableStateOf("") }
    var savedTo by remember { mutableStateOf<String?>(null) }
    var downloading by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onInitialize(
            { ready = true; busy = false; status = "Siap dipakai" },
            { busy = false; status = "Gagal inisialisasi: $it" }
        )
    }

    val rawFormats = info?.formats.orEmpty().filter { !it.formatId.isNullOrBlank() }
    val videoChoices = rawFormats
        .filter { it.height > 0 && !it.vcodec.isNullOrBlank() && it.vcodec != "none" }
        .groupBy { it.height }
        .mapNotNull { (_, formats) ->
            val ch
