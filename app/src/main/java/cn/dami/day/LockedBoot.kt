package cn.dami.day

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.UserManager
import android.util.AtomicFile
import java.io.File
import androidx.core.app.NotificationCompat

/**
 * A newly restarted, still encrypted phone can give ONE neutral heads-up at
 * the next planned time. Never copy the family ledger, identity, event name,
 * tokens, photos or sync secrets to device-protected storage. On first unlock
 * the normal app recomputes everything from the credential-protected ledger.
 */
internal object LockedBoot {
    private const val PREFS="unlock_bell"
    private const val NOTICE="dami-unlock"
    private const val ID=7332
    const val ACTION="cn.dami.day.UNLOCK_BELL"
    private const val TIME="trigger"
    private const val END="limit"

    fun privateProcess(context:Context):Boolean {
        if(Build.VERSION.SDK_INT>=28) return Application.getProcessName()==context.packageName+":unlock"
        val pid=Process.myPid()
        return context.getSystemService(ActivityManager::class.java).runningAppProcesses
            ?.any { it.pid==pid && it.processName==context.packageName+":unlock" } == true
    }

    private fun prefs(context:Context)=context.createDeviceProtectedStorageContext()
        .getSharedPreferences(PREFS,Context.MODE_PRIVATE)

    internal data class Window(val at:Long,val until:Long) {
        fun liveAt(now:Long)=at>0 && until>=at && until>=now
    }
    fun read(context:Context):Window? {
        val values=prefs(context).all
        return Window(values[TIME] as? Long ?:return null, values[END] as? Long ?:return null)
            .takeIf { it.at>0 && it.until>=it.at }
    }

    // Called only by the normal process, while holding the reminder lock.
    fun store(context:Context, value:Window?) {
        runCatching {
            val receipt=marker(context)
            if (receipt.baseFile.exists() && (value==null || !alreadyRang(context,value.at))) receipt.delete()
            if (value==read(context)) return
            val edit=prefs(context).edit().clear()
            if(value!=null && value.at>0 && value.until>=value.at)
                edit.putLong(TIME,value.at).putLong(END,value.until)
            edit.apply()
        }
    }

    private fun pending(context:Context, flags:Int)=PendingIntent.getBroadcast(context,ID,
        Intent(context,UnlockBellReceiver::class.java).setAction(ACTION),flags or PendingIntent.FLAG_IMMUTABLE)

    // The user can dismiss the notification before unlocking, and the normal
    // process can die during recovery. Only the announced timestamp persists,
    // separately from the upcoming window. Discard it when the target moves.
    private fun marker(context:Context)=AtomicFile(File(
        context.createDeviceProtectedStorageContext().noBackupFilesDir,"unlock_chime"))
    fun alreadyRang(context:Context,at:Long):Boolean = runCatching {
        val file=marker(context)
        file.baseFile.exists() && file.readFully().decodeToString().toLongOrNull()==at
    }.getOrDefault(false)

    internal fun markSent(context:Context,at:Long) {
        val file=marker(context)
        val stream=file.startWrite()
        try {
            stream.write(at.toString().encodeToByteArray())
            file.finishWrite(stream)
        } catch(e:Exception) { file.failWrite(stream); throw e }
    }

    fun handOff(context:Context) { runCatching {
        val alarm=context.getSystemService(AlarmManager::class.java)
        pending(context,PendingIntent.FLAG_NO_CREATE)?.let { alarm.cancel(it) }
        val manager=context.getSystemService(NotificationManager::class.java)
        val notice=manager.activeNotifications.firstOrNull { it.tag==NOTICE && it.id==ID }
        notice?.notification?.extras?.getLong(TIME)?.takeIf { it>0L }?.let {
            if(!alreadyRang(context,it)) markSent(context,it)
        }
        manager.cancel(NOTICE,ID)
    } }

    @SuppressLint("ScheduleExactAlarm","MissingPermission")
    fun runLocked(context:Context) {
        val user=context.getSystemService(UserManager::class.java)
        if (user.isUserUnlocked) return
        val window=read(context) ?:return
        val now=System.currentTimeMillis()
        if (!window.liveAt(now) || alreadyRang(context,window.at)) return
        val manager=context.getSystemService(NotificationManager::class.java)
        if(Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) return
        if(!manager.areNotificationsEnabled() ||
            (manager.getNotificationChannel(CHANNEL)?.importance ?: 0)<=NotificationManager.IMPORTANCE_NONE) return
        if (window.at>now+800L) {
            val alarm=context.getSystemService(AlarmManager::class.java)
            val ticket=pending(context,PendingIntent.FLAG_UPDATE_CURRENT) ?: return
            if (Build.VERSION.SDK_INT<31 || alarm.canScheduleExactAlarms()) {
                try {
                    alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,window.at,ticket)
                    return
                } catch (_:SecurityException) { /* inexact fallback */ }
            }
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,window.at,ticket)
            return
        }
        val open=PendingIntent.getActivity(context,ID,
            Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notice=NotificationCompat.Builder(context,CHANNEL).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("小芽日记").setContentText("手机刚重启，请解锁一次查看提醒。")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open).setOnlyAlertOnce(true).setAutoCancel(true)
            .setTimeoutAfter((window.until-now).coerceAtLeast(1L))
        notice.extras.putLong(TIME,window.at)
        if (!user.isUserUnlocked) {
            manager.notify(NOTICE,ID,notice.build())
            markSent(context,window.at)
        }
        if (user.isUserUnlocked) manager.cancel(NOTICE,ID)
    }
}

// A separate process deliberately does not initialize WorkManager, the family database or
// the normal Application.onCreate code while credential-encrypted data is locked.
class UnlockBellReceiver: BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if(intent.action!=Intent.ACTION_LOCKED_BOOT_COMPLETED && intent.action!=LockedBoot.ACTION)return
        runCatching { LockedBoot.runLocked(context) }
    }
}
