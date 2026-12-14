package kapi.ledger.auto

import android.content.Context

/** Respect a user's dismissal across reader repeats and process recreation.
 * Only random draft IDs are stored; no bill fields, network calls or database writes. */
internal object ReceiptLiveDismissals {
    private const val KEY = "dismissed_drafts"
    private fun prefs(context: Context): android.content.SharedPreferences {
        val p=context.getSharedPreferences("receipt_live_dismissals", Context.MODE_PRIVATE)
        if(!p.getBoolean("page_scoped_v2",false)) p.edit().remove(KEY).remove("page")
            .putBoolean("page_scoped_v2",true).putString("visit",java.util.UUID.randomUUID().toString()).commit()
        return p
    }
    fun visit(context: Context): String = prefs(context).getString("visit", null) ?: java.util.UUID.randomUUID().toString().also {
        prefs(context).edit().putString("visit",it).commit()
    }
    fun beginPage(context: Context, page: String) {
        val key=java.security.MessageDigest.getInstance("SHA-256").digest(page.toByteArray()).joinToString("") { "%02x".format(it) }
        val p=prefs(context)
        if(p.getString("page",null)==key)return
        val old = visit(context)
        p.edit().putString("page",key).remove(KEY).putString("visit",java.util.UUID.randomUUID().toString()).commit()
        BillOverlayService.retireVisit(context, old)
    }
    fun leavePage(context: Context) {
        val p=prefs(context)
        if(p.getString("page",null)==null && p.getString(KEY,"").isNullOrEmpty())return
        val old = visit(context)
        p.edit().remove("page").remove(KEY).putString("visit",java.util.UUID.randomUUID().toString()).commit()
        BillOverlayService.retireVisit(context, old)
    }
    fun contains(context: Context, id: String) = id in prefs(context).getString(KEY, "").orEmpty().split('\n')
    fun record(context: Context, id: String, pageVisit: String = visit(context)) {
        if(pageVisit != visit(context))return
        if (id.isBlank() || '\n' in id) return
        val ids = prefs(context).getString(KEY, "").orEmpty().split('\n').filter { it.isNotBlank() && it != id }
        prefs(context).edit().putString(KEY, (ids + id).takeLast(128).joinToString("\n")).apply()
    }
}
