package com.time_inside.desket_pocket

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class PocketCareWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.Main.immediate) {
        val application = applicationContext as PocketApplication
        CompanionStats.careWorkers++
        val settings = application.getSharedPreferences("pocket-display", Context.MODE_PRIVATE)
        if (!settings.getBoolean("careNotifications", false) || settings.getLong("careNext", 0L) !in 1L..System.currentTimeMillis()) return@withContext Result.success()
        if (!PocketNotices.careAllowed(application)) return@withContext Result.success()
        val model = application.acquire(this@PocketCareWorker)
        try {
            if (model.needsWorkerCare) model.checkCare()
            Result.success()
        } finally { application.release(this@PocketCareWorker) }
    }

    companion object {
        private const val name = "desket-pocket-care"

        fun schedule(context: Context, enabled: Boolean) {
            val work = WorkManager.getInstance(context)
            if (!enabled) work.cancelUniqueWork(name)
            else work.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PocketCareWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setInitialDelay(15, TimeUnit.MINUTES).build())
        }
    }
}
