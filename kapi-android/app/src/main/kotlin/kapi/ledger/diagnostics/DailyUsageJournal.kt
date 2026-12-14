package kapi.ledger.diagnostics

import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Per-day bounded metadata files. Busy days cannot evict every preceding day. */
internal class DailyUsageJournal(
    private val directory:File,
    private val clock:()->Long=System::currentTimeMillis,
    private val limit:Int=512*1024,
    private val days:Int=14,
) {
    private val names=Regex("usage-(\\d{4}-\\d{2}-\\d{2})-(current|previous)\\.log")
    private var nextPrune=0L
    init { require(limit>64 && days in 1..14) }
    private fun date()=Instant.ofEpochMilli(clock()).atZone(ZoneOffset.UTC).toLocalDate()
    private fun files()=directory.listFiles().orEmpty().filter {it.isFile && names.matches(it.name)}
    @Synchronized fun append(event:String) {
        directory.mkdirs();prune()
        val day=date();val current=File(directory,"usage-$day-current.log");val previous=File(directory,"usage-$day-previous.log")
        val bytes=("${Instant.ofEpochMilli(clock())} $event\n").toByteArray(Charsets.UTF_8)
        require(bytes.size<=limit) { "Usage event exceeds file budget" }
        if(current.length()+bytes.size>limit) {
            check(!previous.exists() || previous.delete())
            check(current.renameTo(previous)) { "Usage rotation failed" }
        }
        current.appendBytes(bytes)
    }
    @Synchronized fun snapshot():String {
        prune(true)
        return files().sortedWith(compareBy<File> {it.name.substring(6,16)}.thenBy {if(it.name.endsWith("previous.log"))0 else 1})
            .joinToString("\n") { "# ${it.name}\n${it.readText()}" }
    }
    @Synchronized fun clear(){files().forEach {it.delete()}}
    private fun prune(force:Boolean=false) {
        val now=clock();if(!force && now<nextPrune)return
        nextPrune=now+60*60*1000L
        val first=date().minusDays(days-1L);val last=date()
        files().forEach { f->
            val day=runCatching {LocalDate.parse(names.matchEntire(f.name)!!.groupValues[1])}.getOrNull()
            if(day==null || day<first || day>last)f.delete()
        }
    }
}
