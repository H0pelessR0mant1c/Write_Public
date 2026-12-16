package app.write.android

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import android.widget.RemoteViews

/**
 * Fills logins in other apps and in browsers from Write's vault.
 *
 * The service itself never sees a password: it only finds the username and password boxes and offers a
 * "Write" suggestion. Choosing it opens [AutofillActivity], which asks for the passphrase or fingerprint, shows
 * the matching logins, and hands back just the one picked. Saving a new login works the same way.
 */
class WriteAutofillService : AutofillService() {

    override fun onFillRequest(request: FillRequest, cancel: CancellationSignal, callback: FillCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return callback.onSuccess(null)
        val f = AutofillFields.parse(structure)
        if (f.pkg == packageName || (f.user == null && f.pass == null)) return callback.onSuccess(null)
        val ids = listOfNotNull(f.user, f.pass)

        val intent = Intent(this, AutofillActivity::class.java)
            .putExtra(AutofillActivity.EXTRA_MODE, AutofillActivity.MODE_FILL)
            .putExtra(AutofillActivity.EXTRA_PACKAGE, f.pkg)
            .putExtra(AutofillActivity.EXTRA_DOMAIN, f.trustedDomain())
            .putExtra(AutofillActivity.EXTRA_USER_ID, f.user)
            .putExtra(AutofillActivity.EXTRA_PASS_ID, f.pass)
        val sender = PendingIntent.getActivity(this, REQ_FILL, intent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE).intentSender

        val label = presentation("Write: fill from your vault")
        @Suppress("DEPRECATION")
        val ds = Dataset.Builder(label).apply { ids.forEach { setValue(it, null) } }.setAuthentication(sender).build()
        val resp = FillResponse.Builder().addDataset(ds)
        if (f.pass != null) {
            resp.setSaveInfo(SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_PASSWORD or (if (f.user != null) SaveInfo.SAVE_DATA_TYPE_USERNAME else 0), arrayOf(f.pass!!))
                .apply { f.user?.let { setOptionalIds(arrayOf(it)) } }.build())
        }
        callback.onSuccess(resp.build())
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return callback.onFailure("Nothing to save")
        val f = AutofillFields.parse(structure)
        val pass = f.passValue
        if (pass.isNullOrEmpty() || f.pkg == packageName) return callback.onFailure("No password to save")
        val intent = Intent(this, AutofillActivity::class.java)
            .putExtra(AutofillActivity.EXTRA_MODE, AutofillActivity.MODE_SAVE)
            .putExtra(AutofillActivity.EXTRA_PACKAGE, f.pkg)
            .putExtra(AutofillActivity.EXTRA_DOMAIN, f.trustedDomain())
            .putExtra(AutofillActivity.EXTRA_USERNAME, f.userValue.orEmpty())
            .putExtra(AutofillActivity.EXTRA_PASSWORD, pass)
        val sender = PendingIntent.getActivity(this, REQ_SAVE, intent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE).intentSender
        if (android.os.Build.VERSION.SDK_INT >= 28) callback.onSuccess(sender) else callback.onSuccess()
    }

    private fun presentation(text: String) = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
        setTextViewText(android.R.id.text1, text)
    }

    companion object {
        const val REQ_FILL = 4101
        const val REQ_SAVE = 4102
    }
}

/** The username and password boxes on a screen, found from autofill hints, input types and HTML attributes. */
class AutofillFields(val pkg: String) {
    var user: AutofillId? = null
    var pass: AutofillId? = null
    var userValue: String? = null
    var passValue: String? = null
    var webDomain: String? = null
    private var lastText: Pair<AutofillId, String?>? = null

    /**
     * The web address is believed only when it comes from a known browser. Any other app could claim to be
     * showing "bank.com", so for apps Write matches the app itself instead.
     */
    fun trustedDomain(): String? = webDomain?.takeIf { pkg in BROWSERS }

    companion object {
        val BROWSERS = setOf(
            "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary", "org.chromium.chrome",
            "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus", "org.mozilla.klar",
            "com.microsoft.emmx", "com.brave.browser", "com.opera.browser", "com.opera.mini.native", "com.vivaldi.browser",
            "com.duckduckgo.mobile.android", "com.sec.android.app.sbrowser", "com.huawei.browser", "com.hihonor.browser",
            "com.kiwibrowser.browser", "org.torproject.torbrowser", "com.ecosia.android",
        )

        fun parse(s: AssistStructure): AutofillFields {
            val f = AutofillFields(s.activityComponent?.packageName ?: "")
            for (i in 0 until s.windowNodeCount) f.walk(s.getWindowNodeAt(i).rootViewNode)
            return f
        }
    }

    private fun walk(n: AssistStructure.ViewNode) {
        if (webDomain == null) n.webDomain?.takeIf { it.isNotBlank() }?.let { webDomain = it }
        val id = n.autofillId
        if (id != null && n.autofillType == View.AUTOFILL_TYPE_TEXT && n.visibility == View.VISIBLE) classify(n, id)
        for (i in 0 until n.childCount) walk(n.getChildAt(i))
    }

    private fun classify(n: AssistStructure.ViewNode, id: AutofillId) {
        val value = n.autofillValue?.takeIf { it.isText }?.textValue?.toString()
        when (kind(n)) {
            Kind.PASS -> if (pass == null) {
                pass = id; passValue = value
                // A password box with no labelled username: the text box just before it is the username.
                if (user == null) lastText?.let { (lid, lv) -> user = lid; userValue = lv }
            }
            Kind.USER -> if (user == null) { user = id; userValue = value }
            Kind.OTHER -> lastText = id to value
        }
    }

    private enum class Kind { USER, PASS, OTHER }

    private fun kind(n: AssistStructure.ViewNode): Kind {
        val hints = n.autofillHints.orEmpty().map { it.lowercase() }
        if (hints.any { "password" in it }) return Kind.PASS
        if (hints.any { "username" in it || "email" in it || it == View.AUTOFILL_HINT_PHONE.lowercase() }) return Kind.USER
        val t = n.inputType
        if (t and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT) {
            val v = t and InputType.TYPE_MASK_VARIATION
            if (v == InputType.TYPE_TEXT_VARIATION_PASSWORD || v == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || v == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) return Kind.PASS
            if (v == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || v == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS) return Kind.USER
        }
        if (t and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER && t and InputType.TYPE_MASK_VARIATION == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return Kind.PASS
        val html = n.htmlInfo
        if (html != null && html.tag.equals("input", true)) {
            val attrs = html.attributes.orEmpty().associate { it.first.lowercase() to (it.second ?: "").lowercase() }
            when (attrs["type"]) { "password" -> return Kind.PASS; "email" -> return Kind.USER }
            if (listOf("autocomplete", "name", "id").any { a -> attrs[a]?.let { v -> "password" in v } == true }) return Kind.PASS
            if (listOf("autocomplete", "name", "id").any { a -> attrs[a]?.let { v -> "user" in v || "email" in v || "login" in v } == true }) return Kind.USER
        }
        val words = listOfNotNull(n.idEntry, n.hint?.toString()).joinToString(" ").lowercase()
        if ("password" in words || "passwd" in words) return Kind.PASS
        if ("username" in words || "email" in words || "login" in words || "user_name" in words) return Kind.USER
        return Kind.OTHER
    }
}
