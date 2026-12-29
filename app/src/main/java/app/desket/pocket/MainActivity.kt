package app.desket.pocket

import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

// Set to false when the beta notice is no longer needed.
private const val SHOW_BETA_NOTICE = true

class PocketApplication : Application(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    internal val liveUpdates by lazy { CompanionLiveUpdates(this) }
    private val clients = mutableSetOf<Any>()
    internal var showBetaNotice by mutableStateOf(SHOW_BETA_NOTICE)
        private set

    internal fun dismissBetaNotice() {
        showBetaNotice = false
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(android.app.NotificationManager::class.java).apply {
            cancel("companion-timer-live", 1)
            cancel("companion-timer", 1)
        }
        DiagnosticLogger.init(this)
    }

    internal fun acquire(client: Any): PocketViewModel {
        clients.add(client)
        return ViewModelProvider(this, ViewModelProvider.AndroidViewModelFactory.getInstance(this))[PocketViewModel::class.java]
    }

    internal fun release(client: Any, changing: Boolean = false) {
        clients.remove(client)
        if (!changing && clients.isEmpty()) viewModelStore.clear()
    }
}

class MainActivity : ComponentActivity() {
    private lateinit var pocket: PocketViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pocket = (application as PocketApplication).acquire(this)
        if (savedInstanceState == null) handleIntent(intent)
        enableEdgeToEdge()
        val pocketApplication = application as PocketApplication
        setContent { PocketScreen(pocket, pocketApplication.showBetaNotice, pocketApplication::dismissBetaNotice) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        pocket.openCare = intent.getStringExtra("careCharacter")
        pocket.openCompanion = intent.action == OPEN_COMPANION
        pocket.openStage = intent.action == OPEN_WIDGET_COMPANION
        pocket.openWardrobe = intent.action == OPEN_WIDGET_WARDROBE
        pocket.openSettings = intent.action == OPEN_WIDGET_SETTINGS
        pocket.openGroups = intent.action == OPEN_GROUPS
        pocket.openSync = intent.action == OPEN_SYNC
    }

    override fun onResume() {
        super.onResume()
        pocket.refreshPower()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) pocket.refreshPower()
    }

    override fun onStart() {
        super.onStart()
        DiagnosticLogger.info("app.lifecycle", "app.foreground", category = DiagnosticLogger.Category.System, details = mapOf("active" to true))
        pocket.activity(true)
    }

    override fun onStop() {
        DiagnosticLogger.info("app.lifecycle", "app.background", category = DiagnosticLogger.Category.System, details = mapOf("active" to false))
        pocket.activity(false)
        super.onStop()
    }

    override fun onDestroy() {
        (application as PocketApplication).release(this, isChangingConfigurations)
        super.onDestroy()
    }
}
