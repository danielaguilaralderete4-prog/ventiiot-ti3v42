package cl.inacap.ventiladoriot

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import cl.inacap.ventiladoriot.ui.AuthViewModel
import cl.inacap.ventiladoriot.ui.DeviceViewModel
import cl.inacap.ventiladoriot.ui.screens.AuthScreen
import cl.inacap.ventiladoriot.ui.screens.DashboardScreen
import cl.inacap.ventiladoriot.ui.screens.EventsScreen
import cl.inacap.ventiladoriot.ui.screens.HistoryScreen
import cl.inacap.ventiladoriot.ui.screens.SettingsScreen
import cl.inacap.ventiladoriot.ui.theme.VentiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { VentiTheme { Surface(Modifier.fillMaxSize()) { AppRoot() } } }
    }
}

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    Panel("panel", "Panel", Icons.Filled.Speed),
    Historial("historial", "Historial", Icons.Filled.History),
    Eventos("eventos", "Eventos", Icons.Filled.Shield),
    Ajustes("ajustes", "Ajustes", Icons.Filled.Settings)
}

/** Raiz: sin sesion muestra login/registro; con sesion, la app con barra inferior. */
@Composable
private fun AppRoot() {
    val auth: AuthViewModel = viewModel()
    val user by auth.user.collectAsStateWithLifecycle()
    if (user == null) AuthNav(auth) else MainNav(auth, user!!.uid)
}

@Composable
private fun AuthNav(auth: AuthViewModel) {
    val nav = rememberNavController()
    NavHost(nav, startDestination = "login") {
        composable("login") { AuthScreen(auth, registerMode = false, onSwitch = { nav.navigate("registro") }) }
        composable("registro") { AuthScreen(auth, registerMode = true, onSwitch = { nav.popBackStack() }) }
    }
}

@Composable
private fun MainNav(auth: AuthViewModel, uid: String) {
    val device: DeviceViewModel = viewModel()
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as VentiApp

    // Conexion MQTT compartida: se inicia al haber sesion
    LaunchedEffect(uid) { app.container.device.start(uid) }

    // Permiso de notificaciones en runtime (API 33+)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { device.messages.collect { snackbar.showSnackbar(it) } }

    val nav = rememberNavController()
    val current by nav.currentBackStackEntryAsState()
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = current?.destination?.route == tab.route,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true; restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, tab.label) }, label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad)) {
            NavHost(nav, startDestination = Tab.Panel.route) {
                composable(Tab.Panel.route) { DashboardScreen(device) }
                composable(Tab.Historial.route) { HistoryScreen(device) }
                composable(Tab.Eventos.route) { EventsScreen(device) }
                composable(Tab.Ajustes.route) { SettingsScreen(device, auth) }
            }
        }
    }
}
