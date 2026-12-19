package app.netgate

import android.app.TimePickerDialog
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------
// Data
// ---------------------------------------------------------------------------

data class AppItem(
    val pkg: String,
    val label: String,
    val system: Boolean,
    val enabled: Boolean,
    val installed: Boolean
)

fun loadApps(ctx: Context): List<AppItem> {
    val pm = ctx.packageManager
    return pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
        .filter { it.packageName != ctx.packageName }
        .map {
            AppItem(
                pkg = it.packageName,
                label = pm.getApplicationLabel(it).toString(),
                system = (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                enabled = it.enabled,
                installed = (it.flags and ApplicationInfo.FLAG_INSTALLED) != 0
            )
        }
        .sortedBy { it.label.lowercase() }
}

private fun fmt(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)

private fun pickTime(ctx: Context, initial: Int, onPick: (Int) -> Unit) {
    TimePickerDialog(ctx, { _, h, m -> onPick(h * 60 + m) }, initial / 60, initial % 60, true).show()
}

private val pkgRegex = Regex("^[A-Za-z0-9._]+$")

fun runDebloat(ctx: Context, pkg: String, action: String): String {
    if (!AdbState.connected) return "ADB is not connected. Open the ADB tab first."
    if (!pkgRegex.matches(pkg)) return "Bad package name."
    val cmd = when (action) {
        "disable" -> "pm disable-user --user 0 $pkg"
        "enable" -> "pm enable --user 0 $pkg"
        "uninstall" -> "pm uninstall -k --user 0 $pkg"
        "restore" -> "cmd package install-existing --user 0 $pkg"
        else -> return "Unknown action."
    }
    return try {
        "$ $cmd\n" + Shell.run(ctx, cmd)
    } catch (e: Exception) {
        "Error: ${e.message ?: e.javaClass.simpleName}"
    }
}

// ---------------------------------------------------------------------------
// Root
// ---------------------------------------------------------------------------

@Composable
fun NetGateApp(ctx: Context) {
    var tab by remember { mutableIntStateOf(0) }
    val titles = listOf("Firewall", "Debloat", "ADB")
    Scaffold { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            TabRow(selectedTabIndex = tab) {
                titles.forEachIndexed { i, t ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) })
                }
            }
            when (tab) {
                0 -> FirewallTab(ctx)
                1 -> DebloatTab(ctx)
                else -> AdbTab(ctx)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Firewall tab
// ---------------------------------------------------------------------------

@Composable
fun FirewallTab(ctx: Context) {
    val prefs = remember { Prefs(ctx) }
    var enabled by remember { mutableStateOf(prefs.enabled) }
    var shellMode by remember { mutableStateOf(prefs.shellMode) }
    var mobileOnly by remember { mutableStateOf(prefs.mobileOnly) }
    var schedule by remember { mutableStateOf(prefs.scheduleEnabled) }
    var startMin by remember { mutableIntStateOf(prefs.startMinutes) }
    var endMin by remember { mutableIntStateOf(prefs.endMinutes) }
    var blocked by remember { mutableStateOf(prefs.blocked) }
    var query by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(false) }

    val apps by produceState(emptyList<AppItem>()) {
        value = withContext(Dispatchers.IO) { loadApps(ctx) }
    }

    val vpnLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { Engine.apply(ctx) }

    fun applyNow() {
        if (!prefs.shellMode && prefs.enabled && prefs.blocked.isNotEmpty()) {
            val intent = VpnService.prepare(ctx)
            if (intent != null) {
                vpnLauncher.launch(intent)
                return
            }
        }
        Engine.apply(ctx)
    }

    val shown = apps.filter {
        (showSystem || !it.system) && it.installed &&
            (query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true))
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Card(Modifier.fillMaxWidth().padding(12.dp)) {
                Column(Modifier.padding(12.dp)) {
                    SwitchRow("Firewall on", enabled) {
                        enabled = it
                        prefs.enabled = it
                        applyNow()
                    }
                    SwitchRow("Experimental: block with ADB shell instead of VPN", shellMode) {
                        shellMode = it
                        prefs.shellMode = it
                        applyNow()
                    }
                    SwitchRow("Only block on mobile data (apps work on Wi-Fi)", mobileOnly) {
                        mobileOnly = it
                        prefs.mobileOnly = it
                        applyNow()
                    }
                    SwitchRow("Only block between set times", schedule) {
                        schedule = it
                        prefs.scheduleEnabled = it
                        applyNow()
                    }
                    if (schedule) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(onClick = {
                                pickTime(ctx, startMin) {
                                    startMin = it
                                    prefs.startMinutes = it
                                    applyNow()
                                }
                            }) { Text("From ${fmt(startMin)}") }
                            OutlinedButton(onClick = {
                                pickTime(ctx, endMin) {
                                    endMin = it
                                    prefs.endMinutes = it
                                    applyNow()
                                }
                            }) { Text("Until ${fmt(endMin)}") }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${blocked.size} app(s) selected. Switch an app ON below to block its internet.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search apps") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
            )
            SwitchRow("Show system apps", showSystem, Modifier.padding(horizontal = 12.dp)) {
                showSystem = it
            }
            HorizontalDivider()
        }
        items(shown, key = { it.pkg }) { app ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(app.label, style = MaterialTheme.typography.bodyLarge)
                    Text(app.pkg, style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = app.pkg in blocked,
                    onCheckedChange = { on ->
                        blocked = if (on) blocked + app.pkg else blocked - app.pkg
                        prefs.blocked = blocked
                        applyNow()
                    }
                )
            }
        }
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

// ---------------------------------------------------------------------------
// Debloat tab
// ---------------------------------------------------------------------------

@Composable
fun DebloatTab(ctx: Context) {
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var includeUser by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Pair<AppItem, String>?>(null) }

    val apps by produceState(emptyList<AppItem>(), tick) {
        value = withContext(Dispatchers.IO) { loadApps(ctx) }
    }
    val shown = apps.filter {
        (includeUser || it.system) &&
            (query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true))
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(12.dp)) {
            Text(
                if (AdbState.connected) "ADB connected." else "ADB not connected - open the ADB tab first.",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                "Disable is safest. Remove hides the app for your user only and can be undone with Restore.",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            SwitchRow("Include user apps", includeUser) { includeUser = it }
            if (status.isNotBlank()) {
                Text(status, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f)) {
            items(shown, key = { it.pkg }) { app ->
                val level = Danger.level(ctx, app.pkg, app.system)
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(app.label, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "${app.pkg}  -  " + when {
                            !app.installed -> "removed"
                            !app.enabled -> "disabled"
                            else -> "enabled"
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (level == 2) {
                        Text("Protected - the phone needs this app.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Row {
                            if (!app.installed) {
                                TextButton(onClick = { pending = app to "restore" }) { Text("Restore") }
                            } else {
                                if (app.enabled) {
                                    TextButton(onClick = { pending = app to "disable" }) { Text("Disable") }
                                } else {
                                    TextButton(onClick = { pending = app to "enable" }) { Text("Enable") }
                                }
                                TextButton(onClick = { pending = app to "uninstall" }) { Text("Remove") }
                            }
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }

    val p = pending
    if (p != null) {
        val (app, action) = p
        val warn = Danger.level(ctx, app.pkg, app.system) == 1
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("${action.replaceFirstChar { it.uppercase() }} ${app.label}?") },
            text = {
                Text(
                    if (warn && (action == "disable" || action == "uninstall"))
                        "This is a system app. Disabling or removing the wrong one can break calls, " +
                            "messages, the camera or even boot. Only continue if you know what it does."
                    else
                        "Package: ${app.pkg}"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    scope.launch {
                        status = "Running..."
                        status = withContext(Dispatchers.IO) { runDebloat(ctx, app.pkg, action) }
                        tick++
                    }
                }) { Text("Yes") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } }
        )
    }
}

// ---------------------------------------------------------------------------
// ADB tab
// ---------------------------------------------------------------------------

@Composable
fun AdbTab(ctx: Context) {
    val scope = rememberCoroutineScope()
    var port by remember { mutableStateOf("") }
    var pairPort by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var cmd by remember { mutableStateOf("pm list packages -d") }
    var busy by remember { mutableStateOf(false) }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { PairHelper.show(ctx) }

    fun background(block: () -> String) {
        scope.launch {
            busy = true
            val result = withContext(Dispatchers.IO) {
                try {
                    block()
                } catch (e: Throwable) {
                    "Error: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            AdbState.log(result)
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            if (AdbState.connected) "Status: CONNECTED" else "Status: not connected",
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            "1. Turn on Developer options, then Wireless debugging (needs Wi-Fi, Android 11+).\n" +
                "2. Tap the pairing-helper button below, open 'Pair device with pairing code' in " +
                "Wireless debugging, and type PORT and CODE into the notification.\n" +
                "3. After pairing, tap Connect.",
            style = MaterialTheme.typography.bodySmall
        )

        Button(
            onClick = {
                if (Build.VERSION.SDK_INT >= 33) {
                    notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    PairHelper.show(ctx)
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Start pairing helper (notification)") }

        Button(
            enabled = !busy,
            onClick = { background { Adb.connect(ctx, null) } },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Connect (auto-detect port)") }

        HorizontalDivider()
        Text("Manual options", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = port,
                onValueChange = { port = it.filter(Char::isDigit) },
                label = { Text("Connect port") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                enabled = !busy && port.isNotBlank(),
                onClick = { background { Adb.connect(ctx, port.toIntOrNull()) } }
            ) { Text("Connect") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = pairPort,
                onValueChange = { pairPort = it.filter(Char::isDigit) },
                label = { Text("Pair port") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter(Char::isDigit) },
                label = { Text("Code") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }
        OutlinedButton(
            enabled = !busy && pairPort.isNotBlank() && code.isNotBlank(),
            onClick = { background { Adb.pairAndConnect(ctx, pairPort.toInt(), code) } },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Pair + connect (use split-screen)") }

        HorizontalDivider()
        Text("Shell", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = cmd,
            onValueChange = { cmd = it },
            label = { Text("Command") },
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            enabled = !busy && AdbState.connected,
            onClick = { background { "$ $cmd\n" + Shell.run(ctx, cmd) } },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Run") }

        Text(
            AdbState.logText.ifBlank { "(log is empty)" },
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp
        )
        TextButton(onClick = { AdbState.logText = "" }) { Text("Clear log") }
    }
}
