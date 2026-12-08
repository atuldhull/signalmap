package org.signalmap.ui

import android.Manifest.permission.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

fun hasPreciseLocation(ctx: Context) = ctx.checkSelfPermission(ACCESS_FINE_LOCATION) == PERMISSION_GRANTED

private fun neededPermissions() = buildList {
    add(ACCESS_FINE_LOCATION); add(ACCESS_COARSE_LOCATION)   // together, so the user can pick Precise
    add(READ_PHONE_STATE)
    if (Build.VERSION.SDK_INT >= 33) add(POST_NOTIFICATIONS)
    if (Build.VERSION.SDK_INT >= 29) add(ACTIVITY_RECOGNITION)
}.toTypedArray()

@Composable
fun PermissionScreen(onGranted: () -> Unit) {
    val ctx = LocalContext.current
    var approximateOnly by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(RequestMultiplePermissions()) { res ->
        if (hasPreciseLocation(ctx)) onGranted()
        else approximateOnly = res[ACCESS_COARSE_LOCATION] == true
    }
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Before you start", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("SignalMap needs these permissions to measure signal.", style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        SectionCard {
            PermRow(Icons.Filled.LocationOn, "Precise location",
                "Android only gives Wi-Fi and mobile signal readings to apps with precise location. Used to read signal, not to track you.")
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            PermRow(Icons.Filled.Phone, "Phone state", "Tells your SIMs apart (e.g. Jio and Airtel). We never read your number, IMEI or calls.")
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            PermRow(Icons.Filled.Notifications, "Notifications", "Shows that a survey is running.")
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            PermRow(Icons.Filled.Person, "Physical activity", "Counts your steps so the map follows you as you walk, with only a few taps. Optional.")
        }
        Text("While a walk is running, Android shows a location indicator in the status bar.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (approximateOnly) Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer) {
            Text("You chose Approximate location. Signal readings need Precise: grant again and pick \"Precise\", or turn it on in app settings.",
                Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onErrorContainer)
        }
        Spacer(Modifier.weight(1f))
        Button(onClick = { launcher.launch(neededPermissions()) }, Modifier.fillMaxWidth().height(52.dp)) { Text("Grant permissions") }
        if (approximateOnly) OutlinedButton(onClick = {
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
        }, Modifier.fillMaxWidth()) { Text("Open app settings") }
    }
}

@Composable
private fun PermRow(icon: ImageVector, title: String, body: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
