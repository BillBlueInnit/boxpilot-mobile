package io.github.billblueinnit.boxpilot.nodes

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.WriterException
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import io.github.billblueinnit.boxpilot.design.LocalNotify
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.string
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.NodeInfo
import kotlinx.coroutines.launch

/** Hands the share links of nodes to another app. */
@Composable
fun rememberShare(): (List<String>) -> Unit {
    val context = LocalContext.current
    val actions = rememberActions()
    val scope = rememberCoroutineScope()
    return { keys ->
        scope.launch { actions.attempt { shareNodes(keys) }?.let { context.shareText(it.text) } }
    }
}

fun Context.shareText(text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    startActivity(Intent.createChooser(send, null))
}

@Composable
fun QrDialog(node: NodeInfo, onDismiss: () -> Unit) {
    val actions = rememberActions()
    val clipboard = LocalClipboard.current
    val notify = LocalNotify.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val link by produceState<String?>(null) {
        value = actions.attempt { shareNodes(listOf(node.key)) }?.text
        if (value == null) onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(node.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                // Scanners need dark on light with a margin, whatever the theme.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) { link?.let { QrCode(it) } }
                Text(
                    text(R.string.nodes_share_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                {
                    val copy = link ?: return@TextButton
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("BoxPilot", copy)))
                        notify(context.string(R.string.copied))
                        onDismiss()
                    }
                },
                enabled = link != null,
            ) { Text(text(R.string.nodes_copy_link)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(text(R.string.action_close)) } },
    )
}

@Composable
private fun QrCode(content: String) {
    val matrix = remember(content) { encode(content) } ?: return
    Canvas(Modifier.fillMaxSize()) {
        val cell = size.minDimension / matrix.width
        for (y in 0 until matrix.height) {
            var x = 0
            while (x < matrix.width) {
                if (!matrix[x, y]) {
                    x++
                    continue
                }
                // One rectangle per run, or hairlines show between the cells.
                var end = x
                while (end < matrix.width && matrix[end, y]) end++
                drawRect(Color.Black, Offset(x * cell, y * cell), Size((end - x) * cell, cell + 0.5f))
                x = end
            }
        }
    }
}

private fun encode(content: String): BitMatrix? = try {
    QRCodeWriter().encode(
        content,
        BarcodeFormat.QR_CODE,
        0,
        0,
        mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 0),
    )
} catch (_: WriterException) {
    null
}
