package kapi.ledger.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kapi.ledger.KapiApp
import kapi.ledger.ui.MainActivity
import java.time.LocalDate

class ReminderWorker(context: Context,params: WorkerParameters): CoroutineWorker(context,params) {
    override suspend fun doWork(): Result {
        if (kapi.ledger.privacy.PrivacyAccess.migrationPaused) return Result.success()
        val container=(applicationContext as KapiApp).container
        val today=LocalDate.now()
        val manager=applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("kapi-recurring","周期账单提醒",NotificationManager.IMPORTANCE_DEFAULT))
        if(Build.VERSION.SDK_INT>=33 && ContextCompat.checkSelfPermission(applicationContext,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) return Result.success()
        for(row in container.db.recurringDao().all()) {
            if(!row.enabled || LocalDate.parse(row.nextDate)>today || row.lastNotifiedDate==row.nextDate) continue
            val pending=PendingIntent.getActivity(applicationContext,0,Intent(applicationContext,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification=NotificationCompat.Builder(applicationContext,"kapi-recurring")
                .setSmallIcon(kapi.ledger.R.drawable.ic_launcher_foreground).setContentTitle("${row.title} 已到期")
                .setContentText("预计 ¥${kapi.core.llm.Money.toYuanDisplay(row.amountMinor)}，请核对实际扣款")
                .setContentIntent(pending).setAutoCancel(true).build()
            manager.notify(row.id.hashCode(),notification)
            container.db.recurringDao().put(row.copy(lastNotifiedDate=row.nextDate))
        }
        return Result.success()
    }
}
