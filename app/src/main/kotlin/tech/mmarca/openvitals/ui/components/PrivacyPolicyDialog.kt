package tech.mmarca.openvitals.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.R

@Composable
internal fun PrivacyPolicyDialog(onClose: () -> Unit) {
    val assets = LocalContext.current.assets
    val policy by produceState<List<String>?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            try {
                assets.open("privacy-policy/PRIVACY.md").bufferedReader().use { reader ->
                    reader.lineSequence().joinToString("\n").trim().split("\n\n").filter(String::isNotBlank).flatMap { block ->
                        if (block.startsWith("- ")) block.lines() else listOf(block.replace('\n', ' '))
                    }
                }
            } catch (_: IOException) {
                emptyList()
            }
        }
    }
    val blocks = policy
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Text(
                text = blocks?.firstOrNull()?.removePrefix("# ") ?: stringResource(R.string.privacy_policy_title),
                modifier = Modifier.semantics { heading() },
            )
        },
        text = {
            when {
                blocks == null -> Text(stringResource(R.string.loading))
                blocks.isEmpty() -> Text(stringResource(R.string.unknown_error))
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(blocks.drop(1)) { block ->
                        if (block.startsWith("## ")) {
                            Text(
                                text = block.removePrefix("## "),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.semantics { heading() },
                            )
                        } else {
                            val text = block.replace("**", "").replace("`", "")
                            Text(if (text.startsWith("- ")) "• " + text.removePrefix("- ") else text)
                        }
                    }
                }
            }
        },
        confirmButton = {
            OpenVitalsTextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) }
        },
    )
}
