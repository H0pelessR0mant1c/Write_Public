package app.write.android

import android.content.Intent
import android.os.Bundle
import android.service.autofill.Dataset
import android.view.WindowManager
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.write.core.Library
import app.write.core.vault.AutofillMatch
import app.write.core.vault.VaultItem
import app.write.core.vault.VaultKind
import app.write.ui.Field
import app.write.ui.LocalPalette
import app.write.ui.Pill
import app.write.ui.Toggle
import app.write.ui.Type
import app.write.ui.VaultGate
import app.write.ui.WriteFrame

/**
 * Opened by [WriteAutofillService] when you choose "Write" in a login form, or when an app offers to save a login.
 * Write must be unlocked and the vault opened (passphrase or fingerprint) before anything is shown or returned.
 */
class AutofillActivity : ComponentActivity() {
    private val state get() = (application as WriteApp).state

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val platform = AndroidPlatform(this)
        enableEdgeToEdge()
        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_FILL
        val pkg = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val domain = intent.getStringExtra(EXTRA_DOMAIN)
        val appName = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        setResult(RESULT_CANCELED)
        setContent {
            WriteFrame(state, platform) { session ->
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    if (!state.vaultOpen) VaultGate(state, session)
                    else if (mode == MODE_SAVE) SaveScreen(session, pkg, appName, domain)
                    else FillScreen(session, pkg, appName, domain)
                }
            }
        }
    }

    override fun onUserInteraction() { super.onUserInteraction(); state.touch() }

    override fun onStop() {
        super.onStop()
        // Sync runs only while Write itself is on screen.
        if (!WriteActivity.visible) state.stopSync()
    }

    @Composable
    private fun FillScreen(session: Library.Session, pkg: String, appName: String, domain: String?) {
        val p = LocalPalette.current
        val items by session.vault.items.collectAsState()
        val matched = remember(items) { if (domain != null) AutofillMatch.forDomain(items.values, domain) else AutofillMatch.forApp(items.values, pkg) }
        var query by remember { mutableStateOf("") }
        var link by remember { mutableStateOf(domain == null) }
        val where = domain ?: appName
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Fill in $where", style = Type.title, color = p.fg)
            if (domain == null) Text("App: $pkg", style = Type.small, color = p.muted)
            val list = if (matched.isNotEmpty() && query.isEmpty()) matched else {
                if (matched.isEmpty()) Text(
                    if (domain != null) "No login saved for $domain. Search below only if you're sure this is the right site: a look-alike site is the most common trick."
                    else "No login linked to this app yet. Only pick one if this really is $appName.", style = Type.small, color = p.warn)
                Field(query, { query = it }, "Search the vault")
                AutofillMatch.logins(items.values).filter { query.isBlank() || it.searchText().contains(query, ignoreCase = true) }.sortedBy { it.title.lowercase() }
            }
            if (matched.isEmpty()) Toggle(if (domain != null) "Remember this login for $domain" else "Remember this login for $appName", link) { link = it }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(list, key = { it.id }) { item ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { pick(session, item, pkg, domain, link && matched.isEmpty()) }.padding(12.dp)) {
                        Text(item.title.ifBlank { "Untitled" }, style = Type.body, color = p.fg)
                        Text(item.subtitle(), style = Type.small, color = p.muted)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Pill("Cancel") { finish() } }
        }
    }

    private fun pick(session: Library.Session, item: VaultItem, pkg: String, domain: String?, link: Boolean) {
        if (link) runCatching {
            session.vault.update(if (domain != null) item.copy(urls = item.urls + "https://$domain") else AutofillMatch.linkApp(item, pkg))
        }
        val userId = intent.parcelable<AutofillId>(EXTRA_USER_ID)
        val passId = intent.parcelable<AutofillId>(EXTRA_PASS_ID)
        val view = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply { setTextViewText(android.R.id.text1, item.title) }
        @Suppress("DEPRECATION")
        val ds = Dataset.Builder(view).apply {
            userId?.let { setValue(it, AutofillValue.forText(item.username), view) }
            passId?.let { setValue(it, AutofillValue.forText(item.password), view) }
        }.build()
        setResult(RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, ds))
        finish()
    }

    @Composable
    private fun SaveScreen(session: Library.Session, pkg: String, appName: String, domain: String?) {
        val p = LocalPalette.current
        val username = intent.getStringExtra(EXTRA_USERNAME).orEmpty()
        val password = intent.getStringExtra(EXTRA_PASSWORD).orEmpty()
        val items by session.vault.items.collectAsState()
        val existing = remember(items) {
            (if (domain != null) AutofillMatch.forDomain(items.values, domain) else AutofillMatch.forApp(items.values, pkg)).firstOrNull { it.username == username }
        }
        var title by remember { mutableStateOf(existing?.title ?: (domain ?: appName)) }
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (existing != null) "Update the saved password?" else "Save this login in Write?", style = Type.title, color = p.fg)
            Text((if (domain != null) "Site: $domain" else "App: $appName ($pkg)") + "\nUsername: " + username.ifBlank { "(none)" } + "\nPassword: " + "•".repeat(minOf(password.length, 16)),
                style = Type.body, color = p.fg)
            if (existing == null) Field(title, { title = it.take(200) }, "Name")
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill(if (existing != null) "Update" else "Save", on = true, enabled = password.isNotEmpty()) {
                    runCatching {
                        if (existing != null) session.vault.update(existing.copy(password = password))
                        else session.vault.create(VaultItem(id = "", kind = VaultKind.LOGIN, title = title.ifBlank { domain ?: appName }, username = username, password = password,
                            urls = listOf(if (domain != null) "https://$domain" else AutofillMatch.APP_SCHEME + pkg), createdAt = 0, updatedAt = 0))
                    }
                    finish()
                }
                Pill("Not now") { finish() }
            }
        }
    }

    companion object {
        const val EXTRA_MODE = "app.write.autofill.MODE"
        const val EXTRA_PACKAGE = "app.write.autofill.PACKAGE"
        const val EXTRA_DOMAIN = "app.write.autofill.DOMAIN"
        const val EXTRA_USER_ID = "app.write.autofill.USER_ID"
        const val EXTRA_PASS_ID = "app.write.autofill.PASS_ID"
        const val EXTRA_USERNAME = "app.write.autofill.USERNAME"
        const val EXTRA_PASSWORD = "app.write.autofill.PASSWORD"
        const val MODE_FILL = "fill"
        const val MODE_SAVE = "save"
    }
}

@Suppress("DEPRECATION")
private inline fun <reified T : android.os.Parcelable> Intent.parcelable(key: String): T? =
    if (android.os.Build.VERSION.SDK_INT >= 33) getParcelableExtra(key, T::class.java) else getParcelableExtra(key)
