package kapi.ledger.migration

import android.content.*
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.*
import java.io.DataOutputStream
import java.security.MessageDigest
import kapi.ledger.KapiApp
import kapi.ledger.pro.*
import kotlinx.coroutines.*

internal const val OLD = "kapi.ledger.debug"
internal const val NEW = "kapi.ledger"
internal val sourceUri: Uri get() = Uri.parse("content://kapi.ledger.debug.handoff/ledger")

@Suppress("DEPRECATION")
internal fun Context.hasLegacy() = runCatching {
    packageManager.getPackageInfo(OLD,0)
    true
}.getOrDefault(false)

@Suppress("DEPRECATION")
internal fun Context.verifiedPeer(peer:String): Boolean = runCatching {
    require(setOf(packageName,peer) == setOf(OLD,NEW))
    val pm = packageManager
    require(Build.VERSION.SDK_INT >= 28)
    val info = pm.getPackageInfo(peer, PackageManager.GET_SIGNING_CERTIFICATES)
    require(info.longVersionCode >= 2073309L)
    require(pm.resolveContentProvider(peer+".handoff",0)?.packageName == peer)
    // Android may compare the oldest cert across rotated lineages. Pin both CURRENT signers.
    listOf(info,pm.getPackageInfo(packageName,PackageManager.GET_SIGNING_CERTIFICATES)).all {
        sha256Hex(it.signingInfo!!.apkContentsSigners.single().toByteArray()) == ProAppIdentity.RELEASE_CERT
    }
}.getOrDefault(false)

/** No arbitrary paths, URIs, caller-supplied identities or persistent grants. */
class HandoffProvider : ContentProvider() {
    private fun source(): KapiApp {
        val app = requireNotNull(context).applicationContext as KapiApp
        val uid = Binder.getCallingUid()
        if (app.packageName != OLD || callingPackage != NEW ||
            app.packageManager.getPackagesForUid(uid)?.singleOrNull() != NEW ||
            !app.verifiedPeer(NEW)) throw SecurityException()
        return app
    }

    override fun call(method:String,arg:String?,extras:Bundle?): Bundle {
        if (method=="available") {
            val app = requireNotNull(context).applicationContext as KapiApp
            require(app.packageName == NEW && callingPackage == OLD &&
                app.packageManager.getPackagesForUid(Binder.getCallingUid())?.singleOrNull() == OLD &&
                app.verifiedPeer(OLD))
            return Bundle().apply { putBoolean("available",app.handoff.screen.value in setOf("offer","staged")) }
        }
        val transfer = source().handoff
        val id = requireNotNull(arg).also { require(it.matches(Regex("[0-9a-f]{64}"))) }
        return Bundle().apply {
            putString("session",when(method) {
                "session" -> transfer.session(id)
                "commit" -> transfer.commitSource(id, requireNotNull(extras?.getString("session")))
                else -> throw SecurityException()
            })
        }
    }

    override fun openFile(uri:Uri,mode:String): ParcelFileDescriptor {
        val app = source()
        require(mode=="r" && uri.buildUpon().clearQuery().build()==sourceUri)
        val id = requireNotNull(uri.getQueryParameter("id"))
        val session = app.handoff.session(id)
        require(session.isNotEmpty() && session == uri.getQueryParameter("s"))
        val (read,write) = ParcelFileDescriptor.createReliablePipe()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val out = DataOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(write).buffered())
                val settings = TransferSettings.encode(app)
                out.writeUTF(session)
                out.blob(settings)
                out.blob(MessageDigest.getInstance("SHA-256").digest(settings))
                LedgerWire.export(app.container.db, out)
                out.close()
            } catch (e: Exception) { runCatching { write.closeWithError("handoff failed") } }
        }
        return read
    }

    override fun onCreate() = true
    override fun query(u:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):Cursor? = null
    override fun getType(u:Uri):String? = null
    override fun insert(u:Uri,v:ContentValues?):Uri? = throw SecurityException()
    override fun update(u:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int = throw SecurityException()
    override fun delete(u:Uri,s:String?,a:Array<out String>?):Int = throw SecurityException()
}
