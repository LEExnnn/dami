package cn.dami.day

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import java.time.Instant

/** Optional, explicitly user-started foreground sync. Timed alerts are always separate local alarms. */
class OutingService: Service() {
    companion object {
        private const val CHANNEL="dami_outing"
        private const val ID=8302
        private const val END="cn.dami.day.END_OUTING"
        private const val WINDOW=2*60*60_000L
        fun start(context:Context):Boolean = runCatching {
            val app=context.dami
            if(!app.linked || app.homeOnly || !app.reminders.canShow()) return false
            ContextCompat.startForegroundService(context,Intent(context,OutingService::class.java))
            true
        }.getOrDefault(false)
        fun stop(context:Context) { context.stopService(Intent(context,OutingService::class.java)) }
    }
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var running: Job?=null
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private fun notice(text:String):Notification {
        val flags=PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val home=PendingIntent.getActivity(this,ID,Intent(this,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),flags)
        val end=PendingIntent.getService(this,ID,Intent(this,OutingService::class.java).setAction(END),flags)
        return NotificationCompat.Builder(this,CHANNEL)
            .setContentTitle("小芽日记 · 外出同步")
            .setContentText(text).setSmallIcon(R.drawable.ic_notify)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentIntent(home)
            .setOngoing(true).setSilent(true).setOnlyAlertOnce(true)
            .addAction(R.drawable.ic_notify,"结束外出同步",end).build()
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action==END) {stopSelf();return START_NOT_STICKY}
        if(running?.isActive==true) return START_NOT_STICKY
        notifications.createNotificationChannel(NotificationChannel(CHANNEL,"外出同步状态",NotificationManager.IMPORTANCE_LOW))
        try {startForeground(ID,notice("正在和家人核对，结束后仍有本机提醒"))}
        catch(_:RuntimeException){stopSelf();return START_NOT_STICKY}
        val app=dami
        if(!app.linked || app.homeOnly){stopSelf();return START_NOT_STICKY}
        val space=app.space
        val end=SystemClock.elapsedRealtime()+WINDOW
        val wall=System.currentTimeMillis()+WINDOW
        app.outingUntil.value=wall
        val until=clock(Instant.ofEpochMilli(wall).atZone(china).minOfDay())
        running=scope.launch {
            try {
                while(isActive && SystemClock.elapsedRealtime()<end && space==app.space) {
                    val ok=app.sync()
                    ensureActive()
                    val text=when {
                        ok -> "已连上家人 · $until 自动结束"
                        app.issue.value.isNotEmpty() -> "还没连上电脑，暂按手机上的时间提醒"
                        app.partial -> "正在补齐记录，先跟家人对一下"
                        else -> "有记录待核对，请先问家人"
                    }
                    runCatching { notifications.notify(ID,notice(text)) }
                    delay(minOf((end-SystemClock.elapsedRealtime()).coerceAtLeast(1),if(ok) 30_000L else 45_000L))
                }
            }finally{ stopSelf() }
        }
        return START_NOT_STICKY
    }
    override fun onTimeout(startId:Int,fgsType:Int){stopSelf()}
    override fun onDestroy() {
        scope.cancel()
        dami.outingUntil.value=0L
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    override fun onBind(intent:Intent?):IBinder?=null
}
