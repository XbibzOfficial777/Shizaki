package moe.shizuku.manager.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.R
import moe.shizuku.manager.utils.UpdateHelper
import moe.shizuku.manager.utils.releaseNotesText
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale

/** Changelog dialog: version/date/size meta plus markdown-ish sections and bullets. */
@Composable
fun UpdateNotesDialog(
    release: UpdateHelper.Release,
    onDismiss: () -> Unit,
    onUpdate: () -> Unit,
) {
    // Once Update is tapped the dialog stays up and shows the download/install progress
    // (mirrored in a notification if it is dismissed); when the update finishes or
    // fails, progress returns to Idle and the dialog closes itself.
    val progress by UpdateHelper.progress.collectAsState()
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(started, progress) {
        if (started && progress is UpdateHelper.UpdateProgress.Idle) onDismiss()
    }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(R.string.update_whats_new_title, release.version.toString()))
        },
        text = {
            val notes = remember(release.notes) { releaseNotesText(release.notes) }
            val meta = remember(release) {
                val date = runCatching {
                    val parsed = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                        .parse(release.publishedAt)
                    DateFormat.getDateInstance(DateFormat.MEDIUM).format(parsed!!)
                }.getOrNull()
                val size = if (release.sizeBytes > 0)
                    "%.1f MB".format(Locale.US, release.sizeBytes / 1048576.0) else null
                listOfNotNull(release.filename, date, size).joinToString("  ·  ")
            }
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(12.dp))
                when (val state = progress) {
                    is UpdateHelper.UpdateProgress.Downloading -> {
                        if (state.percent != null) {
                            LinearProgressIndicator(
                                progress = { state.percent / 100f },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = stringResource(
                                    R.string.update_downloading_percent, state.percent
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.update_downloading),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    UpdateHelper.UpdateProgress.Installing -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.update_installing),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                    UpdateHelper.UpdateProgress.Idle -> Unit
                }
                if (notes.isEmpty()) {
                    Text(
                        text = stringResource(R.string.update_no_notes),
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    notes.lineSequence().forEach { raw ->
                        val line = raw.trim()
                        when {
                            line.isEmpty() -> Spacer(Modifier.height(8.dp))
                            line.startsWith("#") -> Text(
                                text = line.trimStart('#', ' ').replace("**", ""),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                            )
                            line.startsWith("- ") || line.startsWith("* ") -> Row(
                                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)
                            ) {
                                Text("•  ", style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary)
                                Text(
                                    text = line.drop(2).replace("**", "").replace("`", ""),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            else -> Text(
                                text = line.replace("**", "").replace("`", ""),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            PillButton(
                onClick = {
                    started = true
                    onUpdate()
                },
                enabled = progress is UpdateHelper.UpdateProgress.Idle
            ) { Text(stringResource(R.string.snackbar_action_update)) }
        },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}
