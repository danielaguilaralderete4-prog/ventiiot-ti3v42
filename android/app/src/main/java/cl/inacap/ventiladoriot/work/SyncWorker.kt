package cl.inacap.ventiladoriot.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import cl.inacap.ventiladoriot.VentiApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Sube a Firestore, en lotes, las lecturas y eventos pendientes (restriccion NETWORK_CONNECTED). */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as VentiApp
        if (!app.container.firebaseReady) return Result.success()
        return withContext(Dispatchers.IO) {
            try {
                app.container.firestoreSync.syncAll()
                Result.success()
            } catch (e: Exception) {
                Result.retry()
            }
        }
    }
}
