package kapi.ledger.auto

/** A late event from a covered wallet window must not replace the visible window's
 * owner. Keep known exclusions (chat/gallery) with their actual window as well. */
internal class WalletActivityContexts(private val capacity:Int = 32) {
    private val owners=LinkedHashMap<Pair<String,Int>,String>()

    // A late state from the previous Activity is not a new visit to the front
    // window. Preserve generic events without an ID and explicit navigation.
    fun canRearmFromState(eventId:Int, visibleId:Int):Boolean =
        eventId < 0 || visibleId < 0 || eventId == visibleId

    @Synchronized fun observe(pkg:String,windowId:Int,activity:String) {
        if(windowId<0 || !(activity.startsWith("$pkg.") ||
                (pkg=="com.eg.android.AlipayGphone" && activity.startsWith("com.alipay."))))return
        val key=pkg to windowId
        owners.remove(key);owners[key]=activity
        while(owners.size>capacity)owners.remove(owners.keys.first())
    }

    @Synchronized fun activity(pkg:String,windowId:Int):String = owners[pkg to windowId].orEmpty()
    @Synchronized override fun toString():String=owners.toString()
}
