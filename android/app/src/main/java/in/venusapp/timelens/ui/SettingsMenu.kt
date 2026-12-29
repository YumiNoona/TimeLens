package `in`.venusapp.timelens.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import `in`.venusapp.timelens.data.AppLock
import `in`.venusapp.timelens.data.DailyReports

internal enum class SettingsPage(val title: String, val icon: ImageVector) {
    Lock("App lock", Icons.Outlined.Lock),
    Online("Online backup", Icons.Outlined.CloudUpload),
    Reports("Daily reports", Icons.Outlined.InsertChartOutlined),
    Appearance("Appearance", Icons.Outlined.Palette),
    Goals("Daily goals", Icons.Outlined.Flag),
    Family("Family", Icons.Outlined.People),
    Access("Permissions", Icons.Outlined.VerifiedUser),
    Protection("Blocking protection", Icons.Outlined.Shield),
    Privacy("Tracking & privacy", Icons.Outlined.PrivacyTip),
    Storage("Storage & backup", Icons.Outlined.Storage),
}

@Composable
internal fun SettingsMenu(open: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    val reports = remember { DailyReports(context) }
    val lock = remember { AppLock(context) }

    @Composable
    fun Item(page: SettingsPage, subtitle: String? = null, prominent: Boolean = false) {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open(page) }
            .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Surface(shape = RoundedCornerShape(14.dp),
                color = if (prominent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh) {
                Icon(page.icon, null, Modifier.padding(10.dp).size(22.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(page.title, style = MaterialTheme.typography.titleMedium)
                if(subtitle != null) Text(subtitle, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    @Composable
    fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), content = content)
        }
    }
    @Composable
    fun DividerLine() = HorizontalDivider(Modifier.padding(start = 72.dp, end = 16.dp))

    Group("Quick access") {
        Item(SettingsPage.Lock, if (lock.enabled) "On" else "Off", true)
        DividerLine()
        Item(SettingsPage.Reports, when {
            reports.error != null -> "Check your save folder"
            reports.enabled -> "On · ${reports.format} after midnight"
            else -> "Excel, HTML or JSON"
        }, true)
    }
    Group("Personalize") {
        Item(SettingsPage.Appearance)
        DividerLine()
        Item(SettingsPage.Goals)
    }
    Group("Device & data") {
        Item(SettingsPage.Access, "Activity · Media · Calls · Device admin")
        DividerLine()
        Item(SettingsPage.Family, "Parent approvals · Location sharing")
        DividerLine()
        Item(SettingsPage.Protection, "Blocking PIN · Removal")
        DividerLine()
        Item(SettingsPage.Privacy)
        DividerLine()
        Item(SettingsPage.Storage)
        DividerLine()
        Item(SettingsPage.Online, "Google Drive · GitHub")
    }
}
