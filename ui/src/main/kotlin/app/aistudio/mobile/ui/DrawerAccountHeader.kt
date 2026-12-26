package app.aistudio.mobile.ui

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.Account
import coil3.compose.AsyncImage

/** Only a credential-free HTTPS URL may be fetched for the avatar; every other value keeps the initial fallback. */
internal fun validHttpsAvatarUrl(value: String?): String? = value?.let { raw ->
    runCatching { Uri.parse(raw) }.getOrNull()?.takeIf {
        it.scheme.equals("https", ignoreCase = true) && !it.host.isNullOrBlank() && it.userInfo == null
    }?.toString()
}

/** The fallback remains visible while an optional HTTPS avatar is absent, loading or fails. */
@Composable
internal fun DrawerAccountHeader(account: Account, onClick: () -> Unit) {
    val avatarUrl = validHttpsAvatarUrl(account.avatarUrl)
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("drawer_account")) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Surface(modifier = Modifier.size(48.dp).clearAndSetSemantics { }, shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
                Box(contentAlignment = Alignment.Center) {
                    val initial = account.displayName.trim().codePoints().findFirst().orElse('?'.code)
                    Text(String(Character.toChars(initial)).uppercase(), style = MaterialTheme.typography.titleMedium)
                    if (avatarUrl != null) AsyncImage(model = avatarUrl, contentDescription = null,
                        modifier = Modifier.matchParentSize().clip(CircleShape), contentScale = ContentScale.Crop)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(account.displayName, style = MaterialTheme.typography.titleMedium)
                Text(account.email, style = MaterialTheme.typography.bodySmall)
                Text(stringResource(if (account.hasApiKey) R.string.settings_key_configured else R.string.settings_key_missing),
                    style = MaterialTheme.typography.bodySmall)
                Text(stringResource(if (account.driveLinked) R.string.settings_drive_linked else R.string.settings_drive_unlinked),
                    style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.switch_account), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
