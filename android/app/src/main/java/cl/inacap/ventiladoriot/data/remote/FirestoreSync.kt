package cl.inacap.ventiladoriot.data.remote

import cl.inacap.ventiladoriot.data.local.AppDatabase
import kotlinx.coroutines.tasks.await
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import java.util.Date

/**
 * Subida por lotes a Firestore:
 * devices/vent01/readings/{autoId} y devices/vent01/events/{autoId} (seccion 8).
 */
class FirestoreSync(private val db: AppDatabase) {

    /** Sube lecturas y eventos no sincronizados. Lanza excepcion si falla (el Worker reintenta). */
    suspend fun syncAll(): Int {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return 0
        val fs = FirebaseFirestore.getInstance()
        val base = fs.collection("devices").document("vent01")
        var total = 0

        // Lecturas (lotes de hasta 400 < limite de 500 por batch)
        while (true) {
            val rows = db.readings().unsynced(400)
            if (rows.isEmpty()) break
            val batch = fs.batch()
            rows.forEach { r ->
                batch.set(
                    base.collection("readings").document(),
                    mapOf(
                        "seq" to r.seq, "t" to r.t, "h" to r.h, "fan" to r.fan, "mode" to r.mode,
                        "th" to r.th, "bat" to r.bat, "ts" to Timestamp(Date(r.ts)), "buf" to r.buf, "by" to uid
                    )
                )
            }
            batch.commit().await()
            db.readings().markSynced(rows.map { it.id })
            total += rows.size
        }

        // Eventos
        while (true) {
            val rows = db.events().unsynced(400)
            if (rows.isEmpty()) break
            val batch = fs.batch()
            rows.forEach { e ->
                batch.set(
                    base.collection("events").document(),
                    mapOf("type" to e.type, "detail" to e.detail, "ts" to Timestamp(Date(e.ts)), "uid" to uid)
                )
            }
            batch.commit().await()
            db.events().markSynced(rows.map { it.id })
            total += rows.size
        }

        // Retencion local: conserva 7 dias de datos ya sincronizados
        val limit = System.currentTimeMillis() - 7L * 24 * 3600 * 1000
                    db.readings().deleteSyncedBefore(limit)
            db.events().deleteSyncedBefore(limit)
        return total
    }
}
