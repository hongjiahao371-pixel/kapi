package kapi.ledger.auto

import android.os.SystemClock
import kotlinx.coroutines.*

/** Bounded current-window re-reads, anchored to a visit rather than a previous list repaint.
 * No node, screenshot, financial result or page text is retained here.
 */
internal class WalletPageSettler(
    private val scope:CoroutineScope,
    private val read:suspend(String)->Boolean,
    private val clock:()->Long=SystemClock::elapsedRealtime,
    private val pause:suspend(Long)->Unit={delay(it)},
) {
    private val jobs=mutableMapOf<String,Job>()
    private val started=mutableMapOf<String,Long>()

    @Synchronized fun newVisit(pkg:String) {
        started.remove(pkg)
        jobs.remove(pkg)?.cancel()
    }
    @Synchronized fun cancelAll() {
        val old=jobs.values.toList();jobs.clear();started.clear()
        old.forEach {it.cancel()}
    }
    @Synchronized fun active(pkg:String)=jobs[pkg]?.isActive==true

    @Synchronized fun schedule(pkg:String,wallet:Boolean) {
        val at=clock()
        if(jobs[pkg]?.isActive==true || started[pkg]?.let {at-it in 0 until 1_000L}==true)return
        started[pkg]=at
        lateinit var task:Job
        task=scope.launch(start=CoroutineStart.LAZY) {
            try {
                for(offset in if(wallet)listOf(250L,1_200L,2_200L) else listOf(1_200L)) {
                    // Slow Binder reads must not add their duration to every delay.
                    pause((at+offset-clock()).coerceAtLeast(0))
                    currentCoroutineContext().ensureActive()
                    if(read(pkg))break
                }
            } finally {
                synchronized(this@WalletPageSettler) {
                    // An old cancelled visit must never remove a newer visit's job.
                    if(jobs[pkg]===task)jobs.remove(pkg)
                }
            }
        }
        jobs[pkg]=task
        task.start()
    }
}
