package com.time_inside.desket_pocket

import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

class PocketApplication : Application(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    private val clients = mutableSetOf<Any>()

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
        if (savedInstanceState == null) pocket.openCare = intent.getStringExtra("careCharacter")
        enableEdgeToEdge()
        setContent { PocketScreen(pocket) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pocket.openCare = intent.getStringExtra("careCharacter")
    }

    override fun onStart() {
        super.onStart()
        pocket.activity(true)
    }

    override fun onStop() {
        pocket.activity(false)
        super.onStop()
    }

    override fun onDestroy() {
        (application as PocketApplication).release(this, isChangingConfigurations)
        super.onDestroy()
    }
}
