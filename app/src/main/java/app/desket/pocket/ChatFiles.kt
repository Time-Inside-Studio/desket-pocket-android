package app.desket.pocket

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.provider.DocumentsContract
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// desket.chat v1, see dev-specs/dialogue-context.md
private const val maxChatBytes = 8 * 1024 * 1024
private const val maxMessages = 50_000
private const val maxTextUnits = 65_536

internal fun chatArchive(store: TranscriptStore, owner: String): ByteArray {
    val sessions = JSONArray()
    var last = ""
    var messages = JSONArray()
    var size = 0
    var count = 0
    store.export(null) { id, title, row ->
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

// One bitmap at a time. Split on actual layout lines so even a single long message can span pages.
internal class ChatPages(private val save: (Int, Bitmap) -> Unit) {
    private val bitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG)
    private var page = 0
    private var y = 64
    init { bitmap.eraseColor(Color.WHITE) }

    private fun flush() {
        if (y == 64) return
        save(++page, bitmap)
        bitmap.eraseColor(Color.WHITE)
        y = 64
    }
    private fun draw(text: String, header: Boolean) {
        paint.color = if (header) 0xff236660.toInt() else 0xff202832.toInt()
        paint.textSize = if (header) 28f else 36f
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, 952).setLineSpacing(6f, 1f).build()
        var line = 0
        while (line < layout.lineCount) {
            val top = layout.getLineTop(line)
            if (y + layout.getLineBottom(line) - top > 1856) flush()
            while (line < layout.lineCount && y + layout.getLineBottom(line) - top <= 1856) line++
            val height = layout.getLineTop(line) - top
            check(height > 0)
            canvas.save()
            canvas.translate(64f, (y - top).toFloat())
            canvas.clipRect(0, top, 952, top + height)
            layout.draw(canvas)
            canvas.restore()
            y += height
        }
    }
    fun render(store: TranscriptStore, session: String, user: String, name: String) {
        try {
            chatText(store, session, user, name) { label, text ->
                if (y > 1728) flush()
                draw(label, true)
                y += 8
                draw(text, false)
                y += 32
            }
            flush()
        } finally { bitmap.recycle() }
    }
}

@Composable
internal fun ChatFiles(model: PocketViewModel, pocket: PocketState, active: String, enabled: Boolean) {
    val context = LocalContext.current
    val owner = pocket.details.optJSONObject("character")?.optString("id")?.takeIf { it.isNotEmpty() } ?: return
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember(owner, active) { mutableIntStateOf(0) }
    var target by rememberSaveable { mutableStateOf("") }
    var candidate by remember(owner, active) { mutableStateOf<Pair<String, Int>?>(null) }
    val key = "$owner/$active"
    val ready = enabled && !busy && target.isEmpty()
    fun process(uri: Uri?, format: String) {
        val valid = target == key
        target = ""
        if (uri == null || !valid) return
        busy = true
        message = R.string.chat_files_working
        scope.launch {
            try {
                candidate = withContext(Dispatchers.IO) {
                    val store = TranscriptStore(context, owner)
                    val resolver = context.contentResolver
                    val user = context.getString(R.string.chat_files_me)
                    when (format) {
                        "import" -> return@withContext readChat(context, uri, owner)
                        "json" -> {
                            val data = chatArchive(store, owner)
                            checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(data) }
                        }
                        "txt" -> checkNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { writer ->
                            chatText(store, active, user, pocket.name) { label, text ->
                                ensureActive()
                                writer.write("$label\n$text\n\n")
                            }
                        }
                        "png" -> {
                            val parent = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                            val stamp = System.currentTimeMillis()
                            ChatPages { index, image ->
                                ensureActive()
                                val file = "chat-$stamp-" + index.toString().padStart(4, '0') + ".png"
                                val output = checkNotNull(DocumentsContract.createDocument(resolver, parent, "image/png", file))
                                checkNotNull(resolver.openOutputStream(output, "wt")).use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                            }.render(store, active, user, pocket.name)
                        }
                    }
                    null
                }
                message = if (candidate == null) R.string.chat_files_done else 0
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { message = R.string.chat_files_error }
            finally { busy = false }
        }
    }
    val txt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { process(it, "txt") }
    val png = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { process(it, "png") }
    val jsonFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { process(it, "json") }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { process(it, "import") }
    Section(stringResource(R.string.chat_files_title), stringResource(R.string.chat_files_help)) {
        Row {
            TextButton(enabled = ready, onClick = { target = key; txt.launch("chat.txt") }) { Text("TXT") }
            TextButton(enabled = ready, onClick = { target = key; png.launch(null) }) { Text("PNG") }
        }
        Row {
            TextButton(enabled = ready, onClick = { target = key; jsonFile.launch("desket-chat.json") }) { Text(stringResource(R.string.chat_files_export)) }
            TextButton(enabled = ready, onClick = { target = key; open.launch(arrayOf("application/json", "text/plain")) }) { Text(stringResource(R.string.chat_files_import)) }
        }
        if (message != 0) Text(stringResource(message))
    }
    candidate?.let { (file, count) ->
        AlertDialog(onDismissRequest = { candidate = null }, title = { Text(stringResource(R.string.chat_files_import)) },
            text = { Text(stringResource(R.string.chat_files_confirm, count)) }, confirmButton = {
                TextButton(enabled = ready, onClick = {
                    if (model.command("session.import", json("file" to file))) candidate = null else message = R.string.chat_files_error
                }) { Text(stringResource(R.string.chat_files_import)) }
            }, dismissButton = { TextButton(onClick = { candidate = null }) { Text(stringResource(android.R.string.cancel)) } })
    }
}
