package kapi.core.auto

/** Bounded diagnostics vocabulary. No amounts, merchant names, text, rule expressions or tokens. */
class CaptureTimeline(private val clock:()->Long={System.nanoTime()/1_000_000},private val limit:Int=256) {
    enum class Stage { STARTED, RULE_ACCEPTED, RULE_REJECTED, CAPTURING, RETRY_WAIT, FAILED, SKIPPED,
        DRAFTED, DUPLICATE, MERGED, LINKED, POSTED, CLASSIFIED, PRESENTATION_REQUESTED,
        NOTIFICATION_SUBMITTED, NOTIFICATION_REGISTERED, ISLAND_PROMOTED, WINDOW_VISIBLE,
        PRESENTATION_FAILED, DEFERRED, EDITING, CONFIRM_REQUESTED, CONFIRMED, DISMISSED, EXPIRED }
    enum class Reason { NONE, PIPELINE_EXCEPTION, TIMEOUT, RETRY_EXHAUSTED, PAGE_LEFT, SCREEN_LOCKED,
        SESSION_CONSUMED, WRONG_PAGE, MISSING_FIELDS, WINDOW_ADD_FAILED, NOTIFICATION_DISABLED,
        USER_EDITING, USER_DISMISSED, SERVICE_STOPPED, SAVE_FAILED, STALE_RESULT, NEEDS_REVIEW }
    data class Event(val trace:String,val stage:Stage,val reason:Reason,val elapsedMs:Long)
    private val starts=linkedMapOf<String,Long>()
    private val events=ArrayDeque<Event>()
    private val counts=linkedMapOf<String,Long>()
    init {require(limit in 1..2048)}
    @Synchronized fun record(trace:String,stage:Stage,reason:Reason=Reason.NONE):Event {
        require(trace.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        val now=clock();val start=starts.getOrPut(trace){now}
        while(starts.size>limit)starts.remove(starts.keys.first())
        val event=Event(trace,stage,reason,(now-start).coerceAtLeast(0))
        if(events.size==limit)events.removeFirst();events.addLast(event)
        val key=stage.name+"/"+reason.name;counts[key]=(counts[key]?:0)+1
        return event
    }
    @Synchronized fun events():List<Event> = events.toList()
    @Synchronized fun counts():Map<String,Long> = counts.toMap()
    @Synchronized fun clear(){starts.clear();events.clear();counts.clear()}
}
