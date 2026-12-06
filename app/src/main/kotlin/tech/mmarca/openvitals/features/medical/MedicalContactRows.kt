package tech.mmarca.openvitals.features.medical

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.setSensitiveText
import tech.mmarca.openvitals.domain.medical.ContactSystem
import tech.mmarca.openvitals.domain.medical.SummaryValue
import tech.mmarca.openvitals.domain.medical.bookingLinkOf
import tech.mmarca.openvitals.ui.components.DetailRow
import tech.mmarca.openvitals.ui.theme.Spacing

/**
 * One way to reach a doctor, a clinic or a place. A phone number opens the dialer, an email
 * address a mail app and a web address the browser: another app does the reaching, so this one
 * needs no network. Any other way, such as a fax, is shown as text. [typedHere] is true for a
 * record entered in this app, whose link is the one for booking.
 */
@Composable
internal fun MedicalContactRow(contact: SummaryValue.Contact, typedHere: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val intent = contactIntent(contact)
    val system = contact.system
    if (intent == null || system == null) {
        DetailRow(label = stringResource(R.string.medical_field_contact), value = contact.value, modifier = modifier)
        return
    }
    val label = stringResource(system.labelRes(typedHere))
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = label, role = Role.Button) { openContact(context, intent, contact.value) },
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = when (system) {
                ContactSystem.PHONE -> Icons.Outlined.Phone
                ContactSystem.EMAIL -> Icons.Outlined.Email
                ContactSystem.LINK -> Icons.AutoMirrored.Outlined.OpenInNew
            },
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text = contact.value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@StringRes
private fun ContactSystem.labelRes(typedHere: Boolean): Int = when (this) {
    ContactSystem.PHONE -> R.string.medical_entry_phone
    ContactSystem.EMAIL -> R.string.medical_entry_email
    ContactSystem.LINK -> if (typedHere) R.string.medical_entry_booking_link else R.string.medical_contact_link
}

/** What opens [contact], or null for a way this app does not act on and a link that is not a web address. */
private fun contactIntent(contact: SummaryValue.Contact): Intent? = when (contact.system) {
    ContactSystem.PHONE -> Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", contact.value.trim(), null))
    ContactSystem.EMAIL -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", contact.value.trim(), null))
    ContactSystem.LINK -> bookingLinkOf(contact.value)?.let { Intent(Intent.ACTION_VIEW, it.toUri()) }
    null -> null
}

/** A phone with no app for it, such as a tablet with no dialer, gets the value on the clipboard instead. */
private fun openContact(context: Context, intent: Intent, value: String) {
    runCatching { context.startActivity(intent) }.onFailure {
        context.getSystemService(ClipboardManager::class.java)?.setSensitiveText("OpenVitals", value)
    }
}
