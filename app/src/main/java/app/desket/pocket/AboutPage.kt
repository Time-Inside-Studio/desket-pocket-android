package app.desket.pocket

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class AboutRepository(
    val label: String,
    val display: String,
    val url: String,
)

private data class AboutPerson(
    val name: String,
    val github: String,
    val email: String,
    val profileUrl: String,
    val role: String? = null,
    val showEmail: Boolean = true,
)

private data class AboutOpenSourceProject(
    val name: String,
    val url: String,
)

private val ABOUT_REPOSITORIES = listOf(
    AboutRepository("Desket Core", "Time-Inside-Studio/desket-core", "https://github.com/Time-Inside-Studio/desket-core"),
    AboutRepository("Desket (for Windows / macOS)", "Time-Inside-Studio/desket", "https://github.com/Time-Inside-Studio/desket"),
    AboutRepository("Desket Pocket (for Android)", "Time-Inside-Studio/desket-pocket-android", "https://github.com/Time-Inside-Studio/desket-pocket-android"),
    AboutRepository("Desket Pocket (for iOS / iPadOS)", "Time-Inside-Studio/desket-pocket-apple", "https://github.com/Time-Inside-Studio/desket-pocket-apple"),
)

private val ABOUT_AUTHORS = listOf(
    AboutPerson(
        name = "霜叶渔火",
        github = "shuangyeyuhuo",
        email = "colour_sy@qq.com",
        profileUrl = "https://github.com/shuangyeyuhuo",
        role = "初版文治桌宠 & 产品设计",
    ),
    AboutPerson(
        name = "玖叁",
        github = "colour93",
        email = "x@fur93.icu",
        profileUrl = "https://github.com/colour93",
        role = "工程化开发",
    ),
    AboutPerson(
        name = "阿泰",
        github = "torahiko",
        email = "srkgou@gmail.com",
        profileUrl = "https://github.com/torahiko",
        role = "协助开发",
    ),
)

private val ABOUT_SPECIAL_THANKS = listOf(
    AboutPerson(
        name = "Kaito",
        github = "Ishikawa-Kaito",
        email = "x@ikaito.icu",
        profileUrl = "https://github.com/Ishikawa-Kaito",
        showEmail = false,
    ),
)

private val ABOUT_DEEP_TESTERS = listOf("Kaito", "Adrain", "Emergence", "懷念", "熊岂")

private val ABOUT_TESTERS = listOf("咲伊", "小恨同学", "天门冬氨酸", "接與", "浣", "a9", "黯")

// Sorted by total Afdian support amount descending; usernames only.
private val ABOUT_AFDIAN_SUPPORTERS = listOf(
    "香草草莓蛋糕",
    "百里胖胖",
    "TIGERni",
    "ink",
    "幕晨",
    "打个盹儿工作室",
    "江屿",
)

private val ABOUT_OPEN_SOURCE_PROJECTS = listOf(
    AboutOpenSourceProject("Jetpack Compose", "https://developer.android.com/compose"),
    AboutOpenSourceProject("Material 3", "https://m3.material.io"),
    AboutOpenSourceProject("Kotlin Coroutines", "https://github.com/Kotlin/kotlinx.coroutines"),
    AboutOpenSourceProject("AndroidX WorkManager", "https://developer.android.com/topic/libraries/architecture/workmanager"),
    AboutOpenSourceProject("AndroidX JavaScriptEngine", "https://developer.android.com/jetpack/androidx/releases/javascriptengine"),
    AboutOpenSourceProject("QuickJS-KT", "https://github.com/dokar3/quickjs-kt"),
    AboutOpenSourceProject("Bouncy Castle", "https://www.bouncycastle.org"),
    AboutOpenSourceProject("Gson", "https://github.com/google/gson"),
    AboutOpenSourceProject("Lottie Android", "https://github.com/airbnb/lottie-android"),
    AboutOpenSourceProject("ZXing Android Embedded", "https://github.com/journeyapps/zxing-android-embedded"),
)

private object AboutAvatarCache {
    private const val CACHE_DIR_NAME = "about-avatars"
    private const val CACHE_TTL_MS = 7L * 24L * 60L * 60L * 1000L
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 6_000
    private const val MAX_AVATAR_BYTES = 512 * 1024

    private val memoryCache = ConcurrentHashMap<String, ImageBitmap>()

    private fun cacheFile(context: Context, github: String): File {
        val dir = File(context.cacheDir, CACHE_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "${github.lowercase()}.img")
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun downloadImage(context: Context, urlString: String): ByteArray? {
        return try {
            if (urlString.startsWith("https://github.com/")) {
                val routed = GithubAccess(context).open(urlString, mapOf("User-Agent" to "Desket-Pocket-Android"))
                return try { routed.inputStream.use { input -> input.readBytes().takeIf { it.isNotEmpty() && it.size <= MAX_AVATAR_BYTES } } } finally { routed.disconnect() }
            }
            var currentUrl = urlString
            repeat(5) {
                val url = URL(currentUrl)
                if (url.protocol != "https") return null
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "Desket-Pocket-Android")
                }
                try {
                    val code = connection.responseCode
                    if (code in 300..399) {
                        val location = connection.getHeaderField("Location") ?: return null
                        currentUrl = URL(URL(currentUrl), location).toString()
                    } else if (code == HttpURLConnection.HTTP_OK) {
                        val contentType = connection.contentType.orEmpty()
                        if (!contentType.startsWith("image/", ignoreCase = true)) return null
                        val bytes = connection.inputStream.use { input ->
                            val buffer = input.readBytes()
                            if (buffer.isEmpty() || buffer.size > MAX_AVATAR_BYTES) null else buffer
                        }
                        return bytes
                    } else {
                        return null
                    }
                } finally {
                    connection.disconnect()
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun decode(bytes: ByteArray): ImageBitmap? {
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }

    fun peekMemory(github: String): ImageBitmap? = memoryCache[github]

    suspend fun load(context: Context, person: AboutPerson): ImageBitmap? = withContext(Dispatchers.IO) {
        memoryCache[person.github]?.let { return@withContext it }

        val file = cacheFile(context, person.github)
        val staleBytes = if (file.isFile) runCatching { file.readBytes() }.getOrNull() else null
        if (staleBytes != null && System.currentTimeMillis() - file.lastModified() < CACHE_TTL_MS) {
            decode(staleBytes)?.let { bitmap ->
                memoryCache[person.github] = bitmap
                return@withContext bitmap
            }
        }

        val normalizedEmail = person.email.trim().lowercase()
        val candidateUrls = buildList {
            if (normalizedEmail.isNotEmpty()) {
                add("https://www.gravatar.com/avatar/${sha256Hex(normalizedEmail)}?s=128&d=404")
            }
            val encodedGithub = URLEncoder.encode(person.github, Charsets.UTF_8.name())
            add("https://github.com/$encodedGithub.png?size=128")
        }

        for (url in candidateUrls) {
            val bytes = downloadImage(context, url) ?: continue
            val bitmap = decode(bytes) ?: continue
            runCatching { file.writeBytes(bytes) }
            memoryCache[person.github] = bitmap
            return@withContext bitmap
        }

        if (staleBytes != null) {
            decode(staleBytes)?.let { bitmap ->
                memoryCache[person.github] = bitmap
                return@withContext bitmap
            }
        }

        null
    }
}

@Composable
private fun PersonAvatar(person: AboutPerson) {
    val context = LocalContext.current
    var bitmap by remember(person.github) { mutableStateOf(AboutAvatarCache.peekMemory(person.github)) }

    LaunchedEffect(person.github, person.email) {
        AboutAvatarCache.load(context.applicationContext, person)?.let { bitmap = it }
    }

    val initial = person.name.firstOrNull()?.toString() ?: "?"
    if (bitmap != null) {
        Image(
            bitmap = bitmap!!,
            contentDescription = person.name,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentScale = ContentScale.Crop,
        )
    } else {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PersonRow(person: AboutPerson, onOpenUrl: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenUrl(person.profileUrl) }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PersonAvatar(person)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = person.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "@${person.github}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!person.role.isNullOrBlank()) {
                Text(
                    text = person.role,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (person.showEmail && person.email.isNotBlank()) {
                Text(
                    text = person.email,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NameChipGroup(names: List<String>) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        names.forEach { name ->
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            ) {
                Text(
                    text = name,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
internal fun AboutPageContent(onDataUsage: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val openUrl: (String) -> Unit = { url -> runCatching { uriHandler.openUri(url) } }

    PageBody {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(64.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
            ) {
                Image(
                    painter = painterResource(R.drawable.desket_icon),
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    contentScale = ContentScale.Fit,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Image(
                    painter = painterResource(R.drawable.desket_pocket_wordmark),
                    contentDescription = "Desket Pocket",
                    modifier = Modifier.height(24.dp),
                    contentScale = ContentScale.Fit,
                )
                Text(
                    "临时小组 · Time Inside Studio",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        GroupedSurface {
            listOf(
                "应用版本" to BuildConfig.VERSION_NAME,
                "构建号" to BuildConfig.VERSION_CODE.toString(),
                "Desket Core" to BuildConfig.DESKET_CORE,
            ).forEachIndexed { index, (label, value) ->
                if (index > 0) GroupedDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value, modifier = Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        UpdatePanel()
        SectionLabel(stringResource(R.string.about_license))
        GroupedSurface {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.about_license_name),
                    modifier = Modifier.clickable { openUrl("https://github.com/Time-Inside-Studio/desket-pocket-android/blob/master/LICENSE") },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.about_license_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SectionLabel("仓库地址")
        GroupedSurface {
            ABOUT_REPOSITORIES.forEachIndexed { index, repo ->
                if (index > 0) GroupedDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { openUrl(repo.url) }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = repo.label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = repo.display,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        SectionLabel("作者")
        GroupedSurface {
            ABOUT_AUTHORS.forEachIndexed { index, author ->
                if (index > 0) GroupedDivider()
                PersonRow(author, openUrl)
            }
        }

        SectionLabel("鸣谢")
        GroupedSurface {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "特别鸣谢",
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ABOUT_SPECIAL_THANKS.forEachIndexed { index, person ->
                    if (index > 0) GroupedDivider()
                    PersonRow(person, openUrl)
                }

                GroupedDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "深度测试用户",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    NameChipGroup(ABOUT_DEEP_TESTERS)
                }

                GroupedDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "测试用户",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    NameChipGroup(ABOUT_TESTERS)
                }

                GroupedDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "爱发电支持用户",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    NameChipGroup(ABOUT_AFDIAN_SUPPORTERS)
                }
            }
        }

        SectionLabel("开源项目")
        GroupedSurface {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ABOUT_OPEN_SOURCE_PROJECTS.forEach { project ->
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                        modifier = Modifier.clickable { openUrl(project.url) },
                    ) {
                        Text(
                            text = project.name,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        GroupedSurface {
            DestinationRow(stringResource(R.string.data_usage_title), onClick = onDataUsage)
        }
    }
}

@Composable
internal fun DataUsagePageContent() {
    PageBody {
        GroupedSurface {
            DataUsageSection(R.string.data_usage_local, R.string.data_usage_local_body)
            GroupedDivider()
            DataUsageSection(R.string.data_usage_ai, R.string.data_usage_ai_body)
            GroupedDivider()
            DataUsageSection(R.string.data_usage_daily, R.string.data_usage_daily_body)
            GroupedDivider()
            DataUsageSection(R.string.data_usage_sync, R.string.data_usage_sync_body)
            GroupedDivider()
            DataUsageSection(R.string.data_usage_display, R.string.data_usage_display_body)
            GroupedDivider()
            DataUsageSection(R.string.update_check, R.string.update_privacy)
            DataUsageSection(R.string.data_usage_network, R.string.data_usage_network_body)
            GroupedDivider()
            DataUsageSection(R.string.data_usage_diagnostics, R.string.data_usage_diagnostics_body)
            GroupedDivider()
            DataUsageSection(R.string.data_usage_manage, R.string.data_usage_manage_body)
        }
    }
}

@Composable
private fun DataUsageSection(title: Int, body: Int) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
