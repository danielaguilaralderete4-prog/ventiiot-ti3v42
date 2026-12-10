package cl.inacap.ventiladoriot

import android.app.Application
import cl.inacap.ventiladoriot.data.local.AppDatabase
import cl.inacap.ventiladoriot.data.mqtt.MqttManager
import cl.inacap.ventiladoriot.data.remote.FirestoreSync
import cl.inacap.ventiladoriot.data.repository.AuthRepository
import cl.inacap.ventiladoriot.data.repository.DeviceRepository
import cl.inacap.ventiladoriot.data.repository.SyncScheduler
import cl.inacap.ventiladoriot.notify.Notifier
import cl.inacap.ventiladoriot.security.SecurePrefs
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Contenedor de dependencias simple (singletons de la aplicacion). */
class AppContainer(app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** true si Firebase quedo inicializado (existe google-services.json). */
    val firebaseReady: Boolean = try {
        FirebaseApp.getApps(app).isNotEmpty() || FirebaseApp.initializeApp(app) != null
    } catch (e: Exception) { false }

    val prefs = SecurePrefs(app)
    val db = AppDatabase.create(app)
    val auth = AuthRepository(firebaseReady, prefs, scope)
    private val mqtt = MqttManager(app, scope)
    val device = DeviceRepository(app, scope, mqtt, db, prefs, auth, Notifier(app))
    val firestoreSync = FirestoreSync(db)
}

class VentiApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        SyncScheduler.schedulePeriodic(this)
    }
}
