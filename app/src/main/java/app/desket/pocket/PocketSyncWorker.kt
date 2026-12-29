package app.desket.pocket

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

internal class PocketSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.Main.immediate) {
        val application = applicationContext as PocketApplication
        CompanionStats.syncWorkers++
        val store = PeerStore(application)
        if (!syncDataAllowed(application) || !store.automatic || store.needsReview || store.devices().isEmpty() ||
            store.nextWait(15) > 0L) return@withContext Result.success()
        val model = application.acquire(this@PocketSyncWorker)
        try {
            if (model.needsWorkerSync) model.backgroundSync(periodic = true, minutes = 15).join()
            Result.success()
        } finally { application.release(this@PocketSyncWorker) }
    }

    companion object {
        private const val name = "desket-pocket-sync"
        fun schedule(context: Context, enabled: Boolean) {
            val work = WorkManager.getInstance(context)
            if (!enabled) work.cancelUniqueWork(name)
            else work.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PocketSyncWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setInitialDelay(15, TimeUnit.MINUTES).build())
        }
    }
}
