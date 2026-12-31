package `in`.venusapp.timelens.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal enum class DialogMark(val image: ImageVector) {
    Shield(Icons.Outlined.Shield), Lock(Icons.Outlined.Lock), Web(Icons.Outlined.Language),
    Apps(Icons.Outlined.Apps), Filter(Icons.Outlined.Tune), Restore(Icons.Outlined.Restore),
    People(Icons.Outlined.People), Delete(Icons.Outlined.DeleteOutline), Cloud(Icons.Outlined.CloudUpload),
    Place(Icons.Outlined.LocationOn), Timer(Icons.Outlined.Schedule), AddPerson(Icons.Outlined.PersonAdd),
    Rules(Icons.AutoMirrored.Outlined.PlaylistAdd), Access(Icons.Outlined.VerifiedUser), Call(Icons.Outlined.Call)
}

@Composable
internal fun DialogEmblem(mark: DialogMark) {
    val scale = remember { Animatable(.75f) }
    LaunchedEffect(Unit) { scale.animateTo(1f, tween(210)) }
    Icon(mark.image, null, Modifier.size(44.dp).graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }, tint = if (mark == DialogMark.Delete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LensDialog(
    mark: DialogMark,
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit = {},
    dismissButton: @Composable () -> Unit = {},
    properties: DialogProperties = DialogProperties(),
) {
    Dialog(onDismissRequest, properties) {
        Surface(Modifier.fillMaxWidth().widthIn(max = 440.dp), shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DialogEmblem(mark)
                    ProvideTextStyle(MaterialTheme.typography.titleMedium.copy(textAlign = TextAlign.Center)) { title() }
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() }
                    }
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
                    dismissButton()
                    confirmButton()
                }
            }
        }
    }
}
