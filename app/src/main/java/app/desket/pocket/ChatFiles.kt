package app.desket.pocket

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// desket.chat v1, see dev-specs/dialogue-context.md
private const val maxChatBytes = 8 * 1024 * 1024
private const val maxBackupBytes = 16 * 1024 * 1024
private const val maxMessages = 50_000
private const val maxTextUnits = 65_536

internal fun chatArchive(store: TranscriptStore, owner: String, sessionIds: Set<String>? = null): ByteArray {
    if (sessionIds != null) check(sessionIds.isNotEmpty())
    val sessions = JSONArray()
    var last = ""
    var messages = JSONArray()
    var size = 0
    var count = 0
    store.export(sessionIds) { id, title, row ->
        if (id != last) {
            last = id
            messages = JSONArray()
            sessions.put(json("title" to title, "messages" to messages))
        }
        size += row.toString().toByteArray().size
        check(size <= maxChatBytes && ++count <= maxMessages && row.getString("text").length <= maxTextUnits)
        messages.put(row)
    }
    check(count > 0)
    return json("format" to "desket.chat", "version" to 1, "characterId" to owner, "sessions" to sessions)
        .toString().toByteArray().also { check(it.size <= maxChatBytes) }
}

private fun readChat(context: Context, uri: Uri, owner: String): Pair<String, Int> {
    val data = ByteArrayOutputStream()
    checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val length = input.read(buffer)
            if (length < 0) break
            check(length + data.size() <= maxChatBytes)
            data.write(buffer, 0, length)
        }
    }
    val text = data.toByteArray().decodeToString(throwOnInvalidSequence = true)
    val file = JSONObject(text)
    check(file.getString("format") == "desket.chat" && file.getInt("version") == 1 && file.getString("characterId") == owner)
    return text to file.getJSONArray("sessions").length().also { check(it > 0) }
}

private fun readBackup(context: Context, uri: Uri, owner: String, packageVersion: String): Pair<String, Int> {
    val data = ByteArrayOutputStream()
    checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val length = input.read(buffer)
            if (length < 0) break
            check(length + data.size() <= maxBackupBytes)
            data.write(buffer, 0, length)
        }
    }
    val text = data.toByteArray().decodeToString(throwOnInvalidSequence = true)
    val file = JSONObject(text)
    check(
        file.getString("format") == "desket.role" && file.getInt("version") == 1 &&
            file.getString("characterId") == owner && file.getString("packageVersion") == packageVersion,
    )
    return text to file.getJSONArray("sessions").length().also { check(it > 0) }
}

internal fun chatText(store: TranscriptStore, session: String, user: String, name: String, emit: (String, String) -> Unit) {
    val date = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
    var found = false
    store.export(session) { _, _, row ->
        val speaker = if (row.getString("role") == "user") user else name
        val time = date.format(Instant.ofEpochMilli(row.getLong("time")))
        emit("[$time] $speaker", row.getString("text").replace("\r\n", "\n").replace('\r', '\n'))
        found = true
    }
    check(found)
}

// Layout at most one 1080 × 8192 image in memory. Prefer breaking between messages.
internal class ChatPages(private val avatar: Bitmap? = null, private val save: (Int, Bitmap) -> Unit) {
    private val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 36f; color = 0xff182832.toInt() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var page = 0
    private val parts = mutableListOf<(Canvas) -> Unit>()
    private var y = 136
    private val maxHeight = 8192

    private fun flush(name: String) {
        if (parts.isEmpty()) return
        val image = Bitmap.createBitmap(1080, y + 16, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(image)
            canvas.drawColor(0xfff1f4f7.toInt())
            paint.color = 0xff202a35.toInt()
            paint.textSize = 40f
            canvas.drawText(android.text.TextUtils.ellipsize(name, TextPaint(paint), 840f, android.text.TextUtils.TruncateAt.END).toString(), 44f, 78f, paint)
            paint.textSize = 28f
            paint.color = 0xff697684.toInt()
            canvas.drawText("#" + (++page), 930f, 76f, paint)
            paint.color = 0xffdce3e9.toInt()
            canvas.drawRect(44f, 112f, 1036f, 114f, paint)
            parts.forEach { it(canvas) }
            save(page, image)
        } finally { image.recycle() }
        y = 136
        parts.clear()
    }

    private fun bubble(canvas: Canvas, mine: Boolean, speaker: String, time: String, layout: StaticLayout, start: Int, end: Int, top: Float) {
        val offset = layout.getLineTop(start)
        val height = layout.getLineTop(end) - offset
        val width = (start until end).maxOf { layout.getLineWidth(it) }.coerceIn(36f, 720f) + 56f
        val x = if (mine) 930f - width else 150f
        val ax = if (mine) 996f else 84f
        paint.color = if (mine) 0xff286e67.toInt() else 0xff586995.toInt()
        canvas.drawCircle(ax, top + 42f, 42f, paint)
        if (!mine && avatar != null && !avatar.isRecycled) {
            canvas.save()
            canvas.clipPath(Path().apply { addCircle(ax, top + 42f, 42f, Path.Direction.CW) })
            val edge = minOf(avatar.width, avatar.height)
            val dx = (avatar.width - edge) / 2
            val dy = (avatar.height - edge) / 2
            canvas.drawBitmap(avatar, Rect(dx, dy, dx + edge, dy + edge), android.graphics.RectF(ax - 42f, top, ax + 42f, top + 84f), paint)
            canvas.restore()
        } else {
            paint.color = Color.WHITE
            paint.textSize = 35f
            paint.textAlign = Paint.Align.CENTER
            if (speaker.isNotEmpty()) canvas.drawText(speaker, 0, speaker.offsetByCodePoints(0, 1), ax, top + 55f, paint)
        }
        paint.color = 0xff657383.toInt()
        paint.textSize = 26f
        paint.textAlign = if (mine) Paint.Align.RIGHT else Paint.Align.LEFT
        val short = android.text.TextUtils.ellipsize(speaker, TextPaint(paint), 395f, android.text.TextUtils.TruncateAt.END)
        canvas.drawText("$short   $time", if (mine) 930f else x, top + 29f, paint)
        paint.textAlign = Paint.Align.LEFT
        paint.color = if (mine) 0xffc8efdf.toInt() else Color.WHITE
        canvas.drawRoundRect(x, top + 48f, x + width, top + 84f + height, 30f, 30f, paint)
        canvas.save()
        canvas.translate(x + 28f, top + 66f - offset)
        canvas.clipRect(0, offset, 720, offset + height)
        layout.draw(canvas)
        canvas.restore()
    }

    fun render(store: TranscriptStore, session: String, user: String, name: String) {
        val date = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
        store.export(session) { _, _, row ->
            val mine = row.getString("role") == "user"
            val speaker = if (mine) user else name
            val time = date.format(Instant.ofEpochMilli(row.getLong("time")))
            val text = row.getString("text").replace("\r\n", "\n").replace('\r', '\n')
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, body, 720).setLineSpacing(6f, 1f)
                .setTextDirection(android.text.TextDirectionHeuristics.LTR).build()
            var line = 0
            while (line < layout.lineCount) {
                val start = line
                val offset = layout.getLineTop(start)
                if (y + layout.height - offset + 136 > maxHeight) flush(name)
                while (line < layout.lineCount && y + layout.getLineBottom(line) - offset + 136 <= maxHeight) line++
                check(line > start)
                val top = y.toFloat()
                val end = line
                parts.add { bubble(it, mine, speaker, time, layout, start, end, top) }
                y += 120 + layout.getLineTop(end) - offset
            }
        }
        flush(name)
        check(page > 0)
    }
}

private fun savePicture(context: Context, filename: String, write: (OutputStream) -> Unit) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, filename)
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Desket")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    val output = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
    try {
        checkNotNull(resolver.openOutputStream(output)).use(write)
        if (Build.VERSION.SDK_INT >= 29) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            check(resolver.update(output, values, null, null) == 1)
        }
    } catch (failure: Throwable) {
        resolver.delete(output, null, null)
        throw failure
    }
}

// Only per-export cache directories are shared. Recipients may open the URI after the chooser closes.
private fun shareFolder(context: Context): File {
    val cache = File(context.cacheDir, "chat-share")
    val expiry = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
    cache.listFiles()?.filter { it.lastModified() < expiry }?.forEach { it.deleteRecursively() }
    return File(cache, java.util.UUID.randomUUID().toString()).also { check(it.mkdirs()) }
}

private fun shareFiles(context: Context, files: List<Uri>, type: String) {
    require(files.isNotEmpty())
    val intent = Intent(if (files.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
        setType(type)
        if (files.size == 1) putExtra(Intent.EXTRA_STREAM, files.first())
        else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files))
        clipData = ClipData.newUri(context.contentResolver, "Desket", files.first()).apply {
            files.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, null))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatShareSheet(
    model: PocketViewModel,
    pocket: PocketState,
    sessionId: String,
    sessionTitle: String,
    enabled: Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val owner = pocket.details.optJSONObject("character")?.optString("id")?.takeIf { it.isNotEmpty() } ?: return
    val scope = rememberCoroutineScope()
    var format by rememberSaveable(owner, sessionId) { mutableStateOf("png") }
    var busy by remember { mutableStateOf(false) }
    var message by remember(owner, sessionId) { mutableIntStateOf(0) }
    var target by rememberSaveable { mutableStateOf("") }
    val key = "$owner/$sessionId"
    val ready = enabled && !busy && target.isEmpty()
    val avatar = model.chatCharacter?.takeIf { it.id == owner }?.let { model.characterAvatars[it.key]?.asAndroidBitmap() }
    val currentKey by rememberUpdatedState(key)

    fun process(uri: Uri?, selectedFormat: String, destination: String) {
        val valid = target == key
        target = ""
        if (!valid || (uri == null && destination == "file")) return
        busy = true
        message = R.string.chat_files_working
        scope.launch {
            val shared = mutableListOf<Uri>()
            try {
                val copiedText = withContext(Dispatchers.IO) {
                    val store = TranscriptStore(context, owner)
                    val resolver = context.contentResolver
                    val user = context.getString(R.string.chat_files_me)
                    if (selectedFormat == "txt" && destination == "clipboard") {
                        val builder = StringBuilder()
                        chatText(store, sessionId, user, pocket.name) { label, text ->
                            ensureActive()
                            builder.append(label).append('\n').append(text).append("\n\n")
                        }
                        return@withContext builder.toString().trimEnd()
                    }
                    val cache = if (destination == "share") shareFolder(context) else null
                    fun write(file: String, block: (OutputStream) -> Unit) {
                        ensureActive()
                        if (cache != null) {
                            val output = File(cache, file)
                            output.outputStream().use(block)
                            shared.add(FileProvider.getUriForFile(context, context.packageName + ".chatfiles", output))
                        } else if (destination == "album") {
                            savePicture(context, file, block)
                        } else {
                            val selected = checkNotNull(uri)
                            val output = if (selectedFormat == "png") {
                                val parent = DocumentsContract.buildDocumentUriUsingTree(selected, DocumentsContract.getTreeDocumentId(selected))
                                checkNotNull(DocumentsContract.createDocument(resolver, parent, "image/png", file))
                            } else selected
                            checkNotNull(resolver.openOutputStream(output, "wt")).use(block)
                        }
                    }
                    if (selectedFormat == "txt") {
                        write("chat.txt") { stream ->
                            val writer = stream.bufferedWriter()
                            chatText(store, sessionId, user, pocket.name) { label, text ->
                                ensureActive()
                                writer.write("$label\n$text\n\n")
                            }
                            writer.flush()
                        }
                    } else {
                        val stamp = System.currentTimeMillis()
                        ChatPages(avatar) { index, image ->
                            val file = "chat-$stamp-" + index.toString().padStart(4, '0') + ".png"
                            write(file) { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                        }.render(store, sessionId, user, pocket.name)
                    }
                    null
                }
                if (currentKey != key) return@launch
                message = when {
                    copiedText != null -> {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("Desket", copiedText))
                        R.string.chat_files_copied
                    }
                    destination == "share" -> {
                        shareFiles(context, shared, if (selectedFormat == "png") "image/png" else "text/plain")
                        0
                    }
                    destination == "album" -> R.string.chat_files_gallery_done
                    else -> R.string.chat_files_saved
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = R.string.chat_files_share_error
            } finally {
                busy = false
            }
        }
    }

    val txtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
        process(it, "txt", "file")
    }
    val pngLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        process(it, "png", "file")
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) process(null, "png", "album")
        else {
            target = ""
            message = R.string.chat_files_denied
        }
    }

    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.chat_files_title), style = MaterialTheme.typography.titleLarge)
                if (sessionTitle.isNotBlank()) {
                    Text(
                        text = sessionTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                listOf(
                    Triple("png", R.string.chat_files_picture, R.string.chat_files_picture_desc),
                    Triple("txt", R.string.chat_files_text, R.string.chat_files_text_desc),
                ).forEach { (value, titleRes, descRes) ->
                    val selected = format == value
                    Surface(
                        onClick = {
                            if (ready) {
                                format = value
                                message = 0
                            }
                        },
                        enabled = ready,
                        modifier = Modifier.weight(1f),
                        shape = MaterialTheme.shapes.large,
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(titleRes),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                )
                                if (selected) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            Text(
                                text = stringResource(descRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = ready,
                    onClick = {
                        target = key
                        process(null, format, "share")
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (format == "png") R.string.chat_files_share_image else R.string.chat_files_share_text))
                }

                if (format == "png") {
                    FilledTonalButton(
                        enabled = ready,
                        onClick = {
                            target = key
                            if (Build.VERSION.SDK_INT < 29) permissionLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            else process(null, "png", "album")
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Text(stringResource(R.string.chat_files_album))
                    }
                    OutlinedButton(
                        enabled = ready,
                        onClick = {
                            target = key
                            pngLauncher.launch(null)
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Text(stringResource(R.string.chat_files_save_folder))
                    }
                } else {
                    FilledTonalButton(
                        enabled = ready,
                        onClick = {
                            target = key
                            process(null, "txt", "clipboard")
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Text(stringResource(R.string.chat_files_copy_text))
                    }
                    OutlinedButton(
                        enabled = ready,
                        onClick = {
                            target = key
                            txtLauncher.launch("chat.txt")
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Text(stringResource(R.string.chat_files_save))
                    }
                }
            }

            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (message != 0) {
                Text(
                    text = stringResource(message),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (message == R.string.chat_files_share_error || message == R.string.chat_files_denied)
                        MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = stringResource(R.string.chat_files_share_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatFiles(model: PocketViewModel, pocket: PocketState, active: String, enabled: Boolean) {
    val context = LocalContext.current
    val owner = pocket.details.optJSONObject("character")?.optString("id")?.takeIf { it.isNotEmpty() } ?: return
    val sessions = pocket.details.rows("sessions")
    val exportableIds = remember(sessions) {
        sessions.filter { it.optInt("messageCount") > 0 }.map { it.getString("id") }
    }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember(owner, active) { mutableIntStateOf(0) }
    var target by rememberSaveable { mutableStateOf("") }
    var candidate by remember(owner, active) { mutableStateOf<Triple<String, Int, Boolean>?>(null) }
    val key = "$owner/$active"
    val ready = enabled && !busy && target.isEmpty()
    var menu by rememberSaveable(key) { mutableStateOf<String?>(null) }
    var selectedSessionIds by remember(owner) { mutableStateOf(exportableIds.toSet()) }
    val currentKey by rememberUpdatedState(key)

    fun process(uri: Uri?, format: String, destination: String = "file", exportIds: Set<String>? = null) {
        val valid = target == key
        target = ""
        if (!valid || (uri == null && destination == "file")) return
        busy = true
        message = R.string.chat_files_working
        scope.launch {
            val shared = mutableListOf<Uri>()
            try {
                val result = withContext(Dispatchers.IO) {
                    if (format == "import") return@withContext readChat(context, checkNotNull(uri), owner)
                    if (format == "backup.restore") return@withContext readBackup(
                        context,
                        checkNotNull(uri),
                        owner,
                        pocket.details.optJSONObject("character")?.optString("version").orEmpty(),
                    )
                    val store = TranscriptStore(context, owner)
                    val resolver = context.contentResolver
                    val cache = if (destination == "share") shareFolder(context) else null
                    fun write(file: String, block: (OutputStream) -> Unit) {
                        ensureActive()
                        if (cache != null) {
                            val output = File(cache, file)
                            output.outputStream().use(block)
                            shared.add(FileProvider.getUriForFile(context, context.packageName + ".chatfiles", output))
                        } else {
                            checkNotNull(resolver.openOutputStream(checkNotNull(uri), "wt")).use(block)
                        }
                    }
                    when (format) {
                        "json" -> {
                            val data = chatArchive(store, owner, exportIds)
                            write("desket-chat.json") { it.write(data) }
                        }
                        "backup" -> {
                            val data = model.roleBackup(owner).toByteArray()
                            write("role.desketbackup") { it.write(data) }
                        }
                    }
                    null
                }
                if (currentKey != key) return@launch
                candidate = result?.let { Triple(it.first, it.second, format == "backup.restore") }
                message = when {
                    result != null -> 0
                    destination == "share" -> {
                        val type = if (format == "backup") "application/octet-stream" else "application/json"
                        shareFiles(context, shared, type)
                        0
                    }
                    else -> R.string.chat_files_done
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = R.string.chat_files_share_error
            } finally {
                busy = false
            }
        }
    }

    val jsonFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        process(it, "json", "file", selectedSessionIds)
    }
    val backupFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        process(it, "backup")
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { process(it, "import") }
    val backupOpen = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { process(it, "backup.restore") }

    OutlinedButton(
        enabled = ready,
        onClick = {
            menu = "main"
            message = 0
        },
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
    ) {
        Text(stringResource(R.string.chat_files_trigger))
    }
    if (message != 0) {
        Text(
            text = stringResource(message),
            style = MaterialTheme.typography.bodySmall,
            color = if (message == R.string.chat_files_error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
    }

    menu?.let { selection ->
        ModalBottomSheet(onDismissRequest = { if (!busy) menu = null }) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (selection) {
                    "main" -> {
                        Text(stringResource(R.string.chat_files_trigger), style = MaterialTheme.typography.titleLarge)
                        Text(
                            stringResource(R.string.chat_files_help),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.chat_files_move), style = MaterialTheme.typography.titleSmall)
                                Text(
                                    stringResource(R.string.chat_files_move_help),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        onClick = {
                                            selectedSessionIds = exportableIds.toSet()
                                            menu = "export"
                                        },
                                        enabled = ready && exportableIds.isNotEmpty(),
                                        modifier = Modifier.weight(1f),
                                        shape = MaterialTheme.shapes.medium,
                                    ) { Text(stringResource(R.string.chat_files_export), maxLines = 1) }
                                    OutlinedButton(
                                        onClick = {
                                            menu = null
                                            target = key
                                            open.launch(arrayOf("application/json", "text/plain"))
                                        },
                                        enabled = ready,
                                        modifier = Modifier.weight(1f),
                                        shape = MaterialTheme.shapes.medium,
                                    ) { Text(stringResource(R.string.chat_files_import), maxLines = 1) }
                                }
                            }
                        }

                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.chat_files_backup), style = MaterialTheme.typography.titleSmall)
                                Text(
                                    stringResource(R.string.chat_files_backup_help),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        onClick = { menu = "backup" },
                                        enabled = ready,
                                        modifier = Modifier.weight(1f),
                                        shape = MaterialTheme.shapes.medium,
                                    ) { Text(stringResource(R.string.chat_files_create), maxLines = 1) }
                                    OutlinedButton(
                                        onClick = {
                                            menu = null
                                            target = key
                                            backupOpen.launch(arrayOf("application/octet-stream", "application/json"))
                                        },
                                        enabled = ready,
                                        modifier = Modifier.weight(1f),
                                        shape = MaterialTheme.shapes.medium,
                                    ) { Text(stringResource(R.string.chat_files_restore_backup), maxLines = 1) }
                                }
                            }
                        }
                    }

                    "export" -> {
                        val validSelection = selectedSessionIds.intersect(exportableIds.toSet())
                        val allSelected = exportableIds.isNotEmpty() && validSelection.size == exportableIds.size
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.chat_files_select_sessions), style = MaterialTheme.typography.titleLarge)
                                Text(
                                    stringResource(R.string.chat_files_select_sessions_help),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.chat_files_selected_count, validSelection.size, exportableIds.size),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                enabled = ready && exportableIds.isNotEmpty(),
                                onClick = {
                                    selectedSessionIds = if (allSelected) emptySet() else exportableIds.toSet()
                                },
                            ) {
                                Text(stringResource(if (allSelected) R.string.chat_files_clear_selection else R.string.chat_files_select_all))
                            }
                        }

                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column {
                                sessions.forEachIndexed { index, session ->
                                    val sid = session.getString("id")
                                    val count = session.optInt("messageCount")
                                    val selectable = count > 0
                                    val checked = sid in validSelection
                                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(enabled = ready && selectable) {
                                                selectedSessionIds = if (checked) validSelection - sid else validSelection + sid
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            enabled = ready && selectable,
                                            onCheckedChange = null,
                                        )
                                        Text(
                                            text = session.getString("title"),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (selectable) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = if (selectable) "$count 条消息" else stringResource(R.string.chat_files_empty_session),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }

                        Button(
                            enabled = ready && validSelection.isNotEmpty(),
                            onClick = {
                                selectedSessionIds = validSelection
                                menu = null
                                target = key
                                jsonFile.launch("desket-chat.json")
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Text(
                                if (validSelection.isNotEmpty())
                                    stringResource(R.string.chat_files_export_selected, validSelection.size)
                                else
                                    stringResource(R.string.chat_files_export_none),
                            )
                        }
                        OutlinedButton(
                            enabled = ready && validSelection.isNotEmpty(),
                            onClick = {
                                menu = null
                                target = key
                                process(null, "json", "share", validSelection)
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Text(stringResource(R.string.chat_files_share))
                        }
                        TextButton(onClick = { menu = "main" }) { Text(stringResource(R.string.chat_files_back)) }
                    }

                    "backup" -> {
                        Text(stringResource(R.string.chat_files_create), style = MaterialTheme.typography.titleLarge)
                        Text(
                            stringResource(R.string.chat_files_backup_help),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            enabled = ready,
                            onClick = {
                                menu = null
                                target = key
                                backupFile.launch("role.desketbackup")
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.medium,
                        ) { Text(stringResource(R.string.chat_files_save)) }
                        OutlinedButton(
                            enabled = ready,
                            onClick = {
                                menu = null
                                target = key
                                process(null, "backup", "share")
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.medium,
                        ) { Text(stringResource(R.string.chat_files_share)) }
                        TextButton(onClick = { menu = "main" }) { Text(stringResource(R.string.chat_files_back)) }
                    }
                }
            }
        }
    }

    candidate?.let { (file, count, isBackup) ->
        AlertDialog(
            onDismissRequest = { candidate = null },
            title = { Text(stringResource(if (isBackup) R.string.chat_files_restore_backup else R.string.chat_files_import)) },
            text = { Text(stringResource(if (isBackup) R.string.chat_files_backup_confirm else R.string.chat_files_confirm, count)) },
            confirmButton = {
                TextButton(
                    enabled = ready,
                    onClick = {
                        if (model.command(if (isBackup) "backup.restore" else "session.import", json("file" to file))) {
                            candidate = null
                            message = if (isBackup) R.string.chat_files_restored else R.string.chat_files_loaded
                        } else {
                            message = R.string.chat_files_error
                        }
                    },
                ) { Text(stringResource(if (isBackup) R.string.chat_files_restore else R.string.chat_files_import)) }
            },
            dismissButton = { TextButton(onClick = { candidate = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}
