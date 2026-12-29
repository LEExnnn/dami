package cn.dami.day

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

internal const val CHANNEL = "dami_daily_v1"
private const val WAKE_UP = "cn.dami.day.ALARM"
private const val CHECK_DUE = "cn.dami.day.CHECK_DUE"
private const val LATER = "cn.dami.day.LATER"
private const val DISMISS_CARD = "cn.dami.day.DISMISS_CARD"
private const val TEST = "cn.dami.day.TEST"
private const val TRIAL_KIND="trial_kind"
private const val TRIAL_TIME="trial_time"
private const val TRIAL_BOOT="trial_boot"
private const val TRIAL_VISIT="trial_visit"
internal enum class PhoneTrial(val duration:Long) {
    BRIGHT(10_000L), LOCK(10_000L), RECENTS(60_000L), WAIT_REBOOT(600_000L), AFTER_REBOOT(30_000L)
}
const val OPEN_CUE = "cn.dami.day.OPEN"
private const val IMMUTABLE = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

internal fun cueIntent(context: Context, cue: Cue) = Intent(context,MainActivity::class.java).apply {
    action=OPEN_CUE
    flags=Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
    putExtra("kind",cue.kind.code)
    putExtra("day",cue.day.toString())
    putExtra("entry",cue.entryId)
    putExtra("cue_token",cue.token)
}

class Reminders(private val app: DamiApp,private val currentTime:()->Long=System::currentTimeMillis) {
    private fun localNow()=java.time.Instant.ofEpochMilli(currentTime()).atZone(china)
    private val alarm=app.getSystemService(AlarmManager::class.java)
    private val manager=app.getSystemService(NotificationManager::class.java)
    @SuppressLint("MissingPermission")
    internal var submitNotice: (Int, Notification) -> Unit = { id,n -> manager.notify(id,n) }
    private val prefs=app.getSharedPreferences("rings", Context.MODE_PRIVATE)
    val popup=MutableStateFlow<Cue?>(null)
    private val queue=mutableListOf<Cue>()
    @Synchronized fun dismiss(token:String?) {
        if(token==null) return
        queue.removeAll{it.token==token}
        if(popup.value?.token==token) {
            if (popup.value?.key=="test") manager.cancel(Kind.NOTE.code.hashCode())
            popup.value=queue.removeFirstOrNull()
        }
    }
    @Synchronized private fun offer(cue:Cue):Boolean {
        val current=popup.value
        // A demo never occupies a place in the family queue. Even when
        // notifications are denied a real cue must replace a visible demo.
        if(cue.key=="test" && current!=null && current.key!="test") return false
        if(current?.key=="test" && cue.key!="test") manager.cancel(Kind.NOTE.code.hashCode())
        if(current==null || current.key=="test" || current.token==cue.token) popup.value=cue
        else if(queue.none{it.token==cue.token}) queue.add(cue)
        return true
    }
    internal val overlay = ReminderOverlay(app)
    @Volatile var visible=false
        set(value) {
            field=value
            if (value) { overlay.clear(); noteTrialVisit() }
        }

    fun createChannel() {
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"小芽的日常提醒",
            NotificationManager.IMPORTANCE_HIGH).apply {
            description="喝奶、准备辅食、回家、休息和家人登记的预约"
            enableVibration(true)
            setShowBadge(true)
            lockscreenVisibility=Notification.VISIBILITY_PRIVATE
        })
    }
    fun permission() = Build.VERSION.SDK_INT<33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED
    internal fun noticeAccess() = when {
        !permission() -> NoticeAccess.PERMISSION
        !NotificationManagerCompat.from(app).areNotificationsEnabled() -> NoticeAccess.APP
        manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE -> NoticeAccess.CHANNEL
        else -> NoticeAccess.ON
    }
    fun canShow() = noticeAccess() == NoticeAccess.ON
    fun headsUp() = (manager.getNotificationChannel(CHANNEL)?.importance ?: 0)>=NotificationManager.IMPORTANCE_HIGH
    fun precise() = Build.VERSION.SDK_INT<31 || alarm.canScheduleExactAlarms()
    fun settings(channel: Boolean=false): Intent {
        return Intent(if(channel) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE,app.packageName).putExtra(Settings.EXTRA_CHANNEL_ID,CHANNEL)
    }
    fun alarmSettings() = Intent("android.settings.REQUEST_SCHEDULE_EXACT_ALARM",Uri.parse("package:"+app.packageName))

    private fun ticker(test: Boolean=false, trialAt:Long=0L) = PendingIntent.getBroadcast(app,if(test) 22 else 21,
        Intent(app,ReminderReceiver::class.java).setAction(if(test) TEST else WAKE_UP)
            .putExtra(TRIAL_TIME,trialAt),IMMUTABLE)

    // API 31+ removes exact alarms when special access is revoked. One ordinary
    // alarm can still check the current plan. Both paths share the delivery lock,
    // expiry checks and token ledger. Neither path replays stale instructions.
    private fun backup() = PendingIntent.getBroadcast(app,23,
        Intent(app,ReminderReceiver::class.java).setAction(CHECK_DUE),IMMUTABLE)

    private fun cancelPlan() {
        LockedBoot.store(app,null)
        alarm.cancel(ticker())
        if (Build.VERSION.SDK_INT >= 31) alarm.cancel(backup())
        prefs.edit().remove("target").apply()
    }

    @Synchronized fun clear() {
        overlay.clear()
        manager.cancelAll()
        cancelPlan()
        alarm.cancel(ticker(true))
        prefs.edit().clear().apply()
        queue.clear();popup.value=null
    }
    private fun basis(t:Timeline,k:Kind): Long {
        if(k==Kind.DIAPER) return (t.stats.lastDiaper?.minute ?: -1).toLong()
        return (t.step(k)?.prepare ?: -1).toLong()
    }

    /** Capture the old time before replacing a plan. An alarm at a new time is a different event,
     * even if the same daily task has already fired. Only replay a moved, still-useful alarm. */
    private fun options(day: LocalDate, remember: Boolean=false, includeDone:Boolean=false): List<Cue> {
        val who=app.role ?: return emptyList()
        val space=app.space
        val t=Timeline(day,app.ledger.day(space,day),app.ledger.plan(space))
        val normal=t.cues(who,app.enabledDiaper,app.repeatFeed,app.muted,app.extraReturn(day))
        val state=prefs.all
        val edit=if(remember) prefs.edit() else null
        val nowMs=currentTime()
        // Android schedules just one target, but many reminders can become due while it
        // sleeps. Remember every future cue, not only the first one, across process restarts.
        val canRecover by lazy {visible || canShow()}
        fun available(c:Cue):Cue? {
            val token=c.token
            val missed=state.containsKey("blocked:$token")
            if(!includeDone && (state.containsKey("done:$token") || (missed && !canRecover))) return null
            val armed=state.containsKey("armed:$token") || missed
            if(!armed && c.at>=nowMs-65_000 && nowMs<=c.until) edit?.putBoolean("armed:$token",true)
            if(c.until<nowMs && armed) edit?.remove("armed:$token")?.remove("blocked:$token")
            return c.copy(armed=armed)
        }
        val valid=normal.map { it.slot }.toSet()
        for(k in state.keys) if(k.startsWith("plan:$day/") && k.removePrefix("plan:") !in valid) {
            val token=k.removePrefix("plan:")+"@"+state[k]
            edit?.remove(k)?.remove("armed:$token")?.remove("blocked:$token")?.remove("moved:$token")
        }
        val cues=normal.mapNotNull { c ->
            val before=state["plan:"+c.slot] as? Long
            val moved=before!=null && before!=c.at
            if(before!=c.at) edit?.putLong("plan:"+c.slot,c.at)
            if(moved) {
                val old=c.slot+"@"+before
                edit?.remove("moved:$old")?.remove("armed:$old")?.remove("blocked:$old")
            }
            // 1.0 used one flag per task. Do not lose a future, rescheduled alarm on update.
            val legacy=state["done:"+c.slot] as? Long
            if(legacy!=null) {
                edit?.remove("done:"+c.slot)
                if(c.at<=legacy+60_000L) edit?.putLong("done:"+c.token,legacy)
            }
            val catchUp=((moved || state.containsKey("moved:"+c.token)) && nowMs in c.at..c.until)
            if(catchUp) edit?.putBoolean("moved:"+c.token,true)
            if(!includeDone && legacy!=null && c.at<=legacy+60_000L) null
            else available(c.copy(catchUp=catchUp))
        }.toMutableList()
        for((k,v) in state) {
            if(!k.startsWith("later:$day/") || v !is Long) continue
            val code=k.substringAfter('/')
            val kind=Kind.entries.firstOrNull{it.code==code} ?: continue
            val ref="basis:$day/$code"
            val previous=state[ref] as? Long
            val step=t.step(kind)
            val changed=kind==Kind.DIAPER && t.stats.completed.any{it.diaper && day.at(it.minute)>=v-11*60_000}
            if(t.record(kind)!=null || changed || !t.relevant(kind) || kind.code in app.muted ||
                (kind==Kind.BACK && who==Role.CAREONE && !app.extraReturn(day)) ||
                (previous!=null && basis(t,kind)!=previous) || (kind==Kind.DIAPER && !app.enabledDiaper) ||
                (previous==null && normal.any { it.kind==kind && it.at>v })) {
                edit?.remove(k)?.remove(ref)
                continue
            }
            if(previous==null) edit?.putLong(ref,basis(t,kind))
            cues.removeAll { it.kind==kind && it.at<=v }
            val again=Cue(day,"again-$code-$v",kind,v,v+25*60_000,step?.voice ?: "帮我看看尿布吧",
                if(kind==Kind.BACK && who==Role.CAREONE && step!=null) step.caretwo else step?.job(who) ?: "看看是否需要更换")
            available(again)?.let(cues::add)
        }
        edit?.apply()
        return cues.sortedBy { it.at }
    }
    private fun upcoming(today: LocalDate, remember:Boolean=false): List<Cue> {
        val twoDays=options(today,remember)+options(today.plusDays(1),remember)
        if(twoDays.any{it.at>=currentTime()}) return twoDays
        val nextVisit=app.ledger.appointments(app.space).firstOrNull {
            it.state==PLANNED && it.day>today.plusDays(1)
        } ?: return twoDays
        return twoDays+options(nextVisit.day,remember)
    }
    fun todayCues(day: LocalDate) = options(day).filter { it.at>currentTime() }
    // Older versions stored a Boolean for missing access. A Long is a short
    // retry deadline after an explicit submission failure with grants still on.
    private fun eligibleAt(cue: Cue, state: Map<String,*>, time: Long): Long {
        val retry = state["blocked:"+cue.token] as? Long ?: return cue.at
        if (visible || retry !in time..time+120_000L) return cue.at
        return maxOf(cue.at,retry)
    }
    private fun nextTarget(cues:List<Cue>, time:Long, target:String?):Pair<Cue,Long>? {
        val state=prefs.all
        return cues.asSequence().filter { it.pendingAt(time,target) }
            .map { it to eligibleAt(it,state,time) }.filter { it.second<=it.first.until }
            .minByOrNull { it.second }
    }
    fun next(): Cue? {
        val today=localNow().toLocalDate()
        val t=currentTime()
        if(!app.alerts) return null
        return nextTarget(upcoming(today),t,prefs.getString("target",null))?.first
    }

    @SuppressLint("ScheduleExactAlarm")
    private fun setAt(whenMs: Long, token: PendingIntent):Boolean {
        if(precise()) {
            try {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,whenMs,token)
                return true
            } catch (_:SecurityException) { /* re-check at delivery and fall back if access changed */ }
        }
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,whenMs,token)
        return false
    }
    fun testDelayed(lockTest:Boolean=false) = startTrial(if(lockTest) PhoneTrial.LOCK else PhoneTrial.BRIGHT)

    // This optional, local self-test owns one separate PendingIntent. It never
    // reuses, dismisses, snoozes or records a real care task. Only one test
    // may be active. No test state is stored before credential unlock.
    private fun bootCount()=runCatching {
        Settings.Global.getInt(app.contentResolver,Settings.Global.BOOT_COUNT,-1)
    }.getOrDefault(-1)

    @Synchronized internal fun activeTrial():PhoneTrial? {
        val mode=PhoneTrial.entries.firstOrNull { it.name==prefs.getString(TRIAL_KIND,null) } ?:return null
        // Timers are cleared by reboot. A countdown from the last boot
        // cannot keep the test buttons locked on the new one.
        if(mode!=PhoneTrial.WAIT_REBOOT) {
            val started=prefs.getInt(TRIAL_BOOT,-1)
            if(started>=0 && bootCount()!=started) return null
        }
        val remaining=prefs.getLong(TRIAL_TIME,0L)-currentTime()
        val grace=if(mode==PhoneTrial.WAIT_REBOOT) 0L else 90_000L
        return mode.takeIf { remaining in -grace..mode.duration }
    }
    internal fun restartLimit():String {
        val at=prefs.getLong(TRIAL_TIME,currentTime())
        return java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss",java.util.Locale.ROOT))
    }
    @Synchronized private fun noteTrialVisit() {
        if(!prefs.contains(TRIAL_KIND)) return
        val visited=when(activeTrial()) {
            PhoneTrial.WAIT_REBOOT -> bootCount()>prefs.getInt(TRIAL_BOOT,Int.MAX_VALUE)
            PhoneTrial.AFTER_REBOOT,PhoneTrial.RECENTS -> true
            else -> false
        }
        if(visited) prefs.edit().putBoolean(TRIAL_VISIT,true).apply()
    }
    private fun forgetTrial() {
        prefs.edit().remove(TRIAL_KIND).remove(TRIAL_TIME).remove(TRIAL_BOOT).remove(TRIAL_VISIT).apply()
        app.notifyChange()
    }
    @Synchronized internal fun cancelTrial() {
        alarm.cancel(ticker(true))
        forgetTrial()
    }
    @Synchronized internal fun startTrial(mode:PhoneTrial):Boolean {
        if (!app.alerts || app.role==null || activeTrial()!=null || mode==PhoneTrial.AFTER_REBOOT) return false
        return armTrial(mode)
    }
    private fun armTrial(mode:PhoneTrial):Boolean {
        val at=currentTime()+mode.duration
        val count=bootCount()
        val edit=prefs.edit().putString(TRIAL_KIND,mode.name).putLong(TRIAL_TIME,at).putInt(TRIAL_BOOT,count)
        if(mode!=PhoneTrial.AFTER_REBOOT) edit.remove(TRIAL_VISIT)
        if(mode==PhoneTrial.WAIT_REBOOT) {
            if(count<0) return false
            alarm.cancel(ticker(true))
        } else setAt(at,ticker(true,at))
        // Only a previous demo is retired. The real reminder IDs and
        // overlay queue are not affected by starting a test.
        manager.cancel(Kind.NOTE.code.hashCode())
        popup.value?.takeIf { it.key=="test" }?.let { dismiss(it.token) }
        overlay.clearPreview()
        edit.apply()
        app.notifyChange()
        return true
    }
    // Only BOOT_COMPLETED can start this countdown. Never on ordinary app
    // launch, package replacement, timezone change or a mere screen unlock.
    @Synchronized internal fun afterTestReboot() {
        if (prefs.getString(TRIAL_KIND,null)!=PhoneTrial.WAIT_REBOOT.name) return
        if (activeTrial()==null || !app.alerts || app.role==null) { forgetTrial();return }
        val old=prefs.getInt(TRIAL_BOOT,-1)
        val new=bootCount()
        if(old<0 || new<old) { forgetTrial();return }
        if(new==old) return
        armTrial(PhoneTrial.AFTER_REBOOT)
    }
    @Synchronized internal fun receiveTrial(at:Long) {
        if(at<=0L || prefs.getLong(TRIAL_TIME,0L)!=at || currentTime()<at-1500L) return
        val mode=activeTrial()
        if(mode==PhoneTrial.WAIT_REBOOT) return
        val reopened=visible || prefs.getBoolean(TRIAL_VISIT,false)
        forgetTrial()
        if(mode==null || !app.alerts || app.role==null) return
        val title=when(mode) {
            PhoneTrial.RECENTS -> "清后台测试"
            PhoneTrial.AFTER_REBOOT -> "重启后提醒测试"
            else -> null
        }
        val retry=when {
            title==null -> null
            reopened -> "中途打开了小芽，请重试。"
            mode==PhoneTrial.RECENTS -> when(runCatching { app.getSystemService(ActivityManager::class.java).appTasks.isEmpty() }.getOrNull()) {
                true -> null
                false -> "小芽还在最近任务里。请划走再试。"
                null -> "手机没法确认是否划走，请手动核对。"
            }
            else -> null
        }
        testNow(timed=true,lockTest=mode==PhoneTrial.LOCK,
            trialTitle=if(retry==null) title else "本次测试还没完成", trialNote=retry)
    }

    @Synchronized fun schedule() {
        if(!app.alerts || app.role==null) {
            cancelPlan()
            return
        }
        val today=localNow().toLocalDate()
        val time=currentTime()
        val edit=prefs.edit()
        for(k in prefs.all.keys) if(k.contains(':') &&
            k.substringAfter(':').substringBefore('/')<today.toString()) edit.remove(k)
        edit.apply()
        val active=prefs.getString("target","")
        val next=nextTarget(upcoming(today,true),time,active)
        if (next==null) {
            // A viewer with appointment notifications may not have anything planned for tomorrow.
            cancelPlan()
        } else {
            val fireAt=maxOf(next.second,time+1200L)
            prefs.edit().putString("target",next.first.token).apply()
            if (Build.VERSION.SDK_INT >= 31 && precise()) {
                // Arm the fallback first so revocation cannot strand the plan
                // between the two calls. Normal delivery replaces this alarm.
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,fireAt+60_000L,backup())
            }
            val exact=setAt(fireAt,ticker())
            if (Build.VERSION.SDK_INT >= 31 && !exact) alarm.cancel(backup())
            LockedBoot.store(app,LockedBoot.Window(next.first.at,next.first.until))
        }
        val current=popup.value
        val notices=manager.activeNotifications
        if (current==null && queue.isEmpty() && notices.isEmpty() && !overlay.busy) return
        val live=options(today,includeDone=true).associateBy{it.token}
        val caution by lazy {app.caution()}
        if (overlay.busy) overlay.reconcile(live,caution)
        if(current!=null || queue.isNotEmpty()) {
            val activePopups=(listOfNotNull(current)+queue).mapNotNull { shown->
                if(shown.day!=today || shown.until<time) null
                else if(shown.key=="test")shown
                else live[shown.token]?.let{ shown.copy(job=it.job+caution) }
            }
            queue.clear();queue.addAll(activePopups.drop(1))
            popup.value=activePopups.firstOrNull()
        }
        notices.forEach { n ->
            val extra=n.notification.extras
            val key=extra.getString("cue_token")
            val code=extra.getString("dami_kind") ?: return@forEach
            if(code==Kind.NOTE.code) return@forEach
            val fresh=live[key]
            if (fresh==null || extra.getLong("expiry",Long.MAX_VALUE)<time) manager.cancel(n.id)
            else if(extra.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()!=fresh.job+caution)
                post(fresh,silent=true)
        }
    }

    private fun closed(cue: Cue) = if(cue.kind.scheduled)
        app.ledger.get(app.space,cue.kind.key(cue.day))?.entry?.deleted==false
        else if(cue.kind==Kind.HAND) DayStats(app.ledger.day(app.space,cue.day)).meetings.none{it.id==cue.entryId}
        else if(cue.entryId!=null) app.ledger.get(app.space,cue.entryId)?.entry?.let { it.deleted || it.state!=PLANNED }!=false
        else false

    @Synchronized internal fun snoozeFromCard(item:FloatingCue): Boolean {
        if(!item.canDelay || item.owner!=app.role || item.space!=app.space || item.cue.until<currentTime())return false
        return snooze(item.cue.kind,item.cue.day,item.cue.token)
    }

    @Synchronized fun snooze(kind: Kind, day: LocalDate, source: String?=null): Boolean {
        val time=localNow()
        if (!app.alerts || day!=time.toLocalDate() || time.minOfDay()>=1430 || (!kind.scheduled && kind!=Kind.DIAPER)) return false
        if(source!=null && options(day,includeDone=true).none{it.kind==kind && it.token==source && it.until>=currentTime()}) return false
        if(kind.code in app.muted || (kind==Kind.DIAPER && !app.enabledDiaper) ||
            (kind==Kind.BACK && app.role==Role.CAREONE && !app.extraReturn(day))) return false
        val timeline=Timeline(day,app.ledger.day(app.space,day),app.ledger.plan(app.space))
        if(!timeline.relevant(kind) || timeline.record(kind)!=null) return false
        prefs.edit().putLong("later:$day/${kind.code}",currentTime()+600_000L)
            .putLong("basis:$day/${kind.code}",basis(timeline,kind)).apply()
        manager.cancel(kind.code.hashCode())
        queue.removeAll{it.kind==kind}
        if(popup.value?.kind==kind) dismiss(popup.value?.token)
        schedule()
        app.notifyChange()
        return true
    }

    @Synchronized fun deliver() {
        if(!app.alerts) return
        val t=currentTime()
        val today=localNow().toLocalDate()
        val target=prefs.getString("target","")
        val state=prefs.all
        val due=options(today,true).filter { it.at<=t+800 && it.until>=t &&
            (it.token==target || it.armed || it.catchUp || it.kind==Kind.HAND || it.at>=t-120_000) }
        // A prepare cue and its matching milk cue share one submission result.
        // Appointments and handovers retain their separate identities.
        val groups=due.filterNot(::closed).groupBy { if(it.kind.milk) it.kind.code else it.token }
        for (group in groups.values) {
            // A later stage can become ready during an earlier one's backoff.
            // A successful newer prompt must retire both original tokens.
            if (group.none { eligibleAt(it,state,t)<=t+800 }) continue
            val cue=group.last()
            val submitted=post(if(cue.catchUp && t-cue.at>65_000L) cue.copy(message="时间有调整，"+cue.message) else cue)
            val backoff=!submitted && canShow()
            val edit=prefs.edit()
            for (item in group) {
                val token=item.token
                if(submitted) edit.putLong("done:"+token,t).remove("moved:"+token)
                    .remove("armed:"+token).remove("blocked:"+token)
                else if (backoff) edit.putLong("blocked:"+token,t+120_000L)
                else edit.putBoolean("blocked:"+token,true)
            }
            edit.apply()
        }
        schedule()
        app.notifyChange()
    }

    /** A notification was tapped over emergency guidance or an unsaved form. Restore just
     * its live in-app cue. Do not vibrate, post another notification or alter the next alarm. */
    @Synchronized fun revisit(token:String,day:LocalDate,space:String) {
        if(!app.alerts || app.space!=space || day!=localNow().toLocalDate())return
        val c=options(day,includeDone=true).firstOrNull{
            it.token==token && currentTime() in (it.at-800)..it.until
        } ?: return
        if(!closed(c) && app.space==space)offer(c.copy(job=c.job+app.caution()))
    }

    @Synchronized fun testNow(timed: Boolean=false, lockTest:Boolean=false,trialTitle:String?=null,trialNote:String?=null) {
        if (timed && !app.alerts) return
        val date=localNow().toLocalDate()
        val sample=Cue(date,"test",Kind.NOTE,currentTime(),currentTime()+180_000,
            trialTitle ?: if(lockTest) "锁屏通知测试" else if(timed) "定时提醒来啦！" else "我来打个招呼！",
            trialNote ?: when {
                lockTest && overlay.screenReady() -> "刚才手机没锁屏，请再试一次。"
                lockTest -> "已发出测试通知，解锁后看通知栏。"
                timed -> "这是一次测试，不用打卡。"
                else -> "能看见小芽，就收到测试提醒啦。"
            })
        if (post(sample) && !lockTest && timed && !visible) overlay.timedPreview(sample)
    }

    @SuppressLint("MissingPermission")
    private fun post(cue: Cue,silent:Boolean=false): Boolean {
        val actual=if(cue.key=="test") cue else cue.copy(job=cue.job+app.caution())
        val queued=visible && !silent && offer(actual)
        if (!canShow()) return queued
        val role=app.role ?: return queued
        val code=cue.kind.code
        val notificationId=(cue.entryId ?: code).hashCode()
        val open=cueIntent(app,cue)
        val content=PendingIntent.getActivity(app,notificationId,open,IMMUTABLE)
        val hidden=NotificationCompat.Builder(app,CHANNEL).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("小芽日记")
            .setContentText(if(cue.key=="test") "测试提醒，不用打卡。" else "有一条照护提醒，解锁查看").build()
        val face=android.graphics.Bitmap.createBitmap(144,144,android.graphics.Bitmap.Config.ARGB_8888)
        app.getDrawable(R.drawable.dami)?.apply {
            setBounds(0,0,144,144)
            draw(android.graphics.Canvas(face))
        }
        val body=actual.job
        val n=NotificationCompat.Builder(app,CHANNEL)
            .setSmallIcon(R.drawable.ic_notify).setLargeIcon(face)
            .setContentTitle(role.label+"，"+cue.message).setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setColor(0xff126653.toInt()).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden).setAutoCancel(true).setContentIntent(content)
            .setTimeoutAfter((cue.until-currentTime()).coerceAtLeast(60_000L))
        val gone=Intent(app, ReminderReceiver::class.java).setAction(DISMISS_CARD)
            .putExtra("cue_token",cue.token)
        n.setDeleteIntent(PendingIntent.getBroadcast(app,cue.token.hashCode(),gone,IMMUTABLE))
        val alreadyRang=cue.key!="test" && LockedBoot.alreadyRang(app,cue.at)
        // Leave the receipt in the shade but don't request a heads-up over
        // emergency instructions or interrupt their narration. Closing that
        // page reveals the in-app queue. Background delivery is unchanged.
        if(silent || alreadyRang || (visible && overlay.protectedPage)) n.setSilent(true).setOnlyAlertOnce(true)
        n.extras.putString("dami_kind",code)
        n.extras.putString("cue_token",cue.token)
        n.extras.putLong("expiry",cue.until)
        n.extras.putLong("cue_time",cue.at)
        if(cue.entryId!=null) n.extras.putString("visit_id",cue.entryId)
        if (cue.kind.scheduled || cue.kind==Kind.DIAPER) {
            val action=Intent(app,ReminderReceiver::class.java).setAction(LATER)
                .putExtra("kind",code).putExtra("day",cue.day.toString()).putExtra("source",cue.token)
            n.addAction(R.drawable.ic_notify,"10 分钟后",PendingIntent.getBroadcast(app,notificationId,action,IMMUTABLE))
        }
        try { submitNotice(notificationId,n.build()) } catch (_:SecurityException) { return queued }
        // Some Android versions silently reject a notification after a policy change.
        if (!canShow()) return queued
        // Never redisplay on a silent text refresh. The timed test is handled separately.
        if (!visible && !silent && !alreadyRang && cue.key!="test") overlay.offer(actual,role,app.space)
        return true
    }
}

class ReminderReceiver: BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        val app=context.dami
        val pending=goAsync()
        app.scope.launch {
            try {
                when(intent.action) {
                    WAKE_UP, CHECK_DUE -> {
                        // One slow network request must not hold up an offline reminder.
                        if(app.linked) {
                            val refresh=app.scope.launch { app.sync(true) }
                            withTimeoutOrNull(2600L) { refresh.join() }
                        }
                        app.reminders.deliver()
                    }
                    TEST -> app.reminders.receiveTrial(intent.getLongExtra(TRIAL_TIME,0L))
                    DISMISS_CARD -> app.reminders.overlay.dismiss(intent.getStringExtra("cue_token"))
                    LATER -> {
                        val kind=Kind.entries.firstOrNull { it.code==intent.getStringExtra("kind") } ?: return@launch
                        if (intent.getStringExtra("day")==now().toLocalDate().toString()) app.reminders.snooze(kind,now().toLocalDate(),intent.getStringExtra("source"))
                    }
                }
            } finally {
                // Let the short-lived main-thread window attach before releasing
                // the alarm broadcast, including after a process cold start.
                android.os.Handler(android.os.Looper.getMainLooper()).post { pending.finish() }
            }
        }
    }
}

class ResetReceiver: BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        if (intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED")) return
        val pending=goAsync()
        if(intent.action==Intent.ACTION_BOOT_COMPLETED) context.dami.phoneSetup.afterUnlock()
        context.dami.scope.launch {
            try {
                context.dami.reminders.schedule()
                if(intent.action==Intent.ACTION_BOOT_COMPLETED) context.dami.reminders.afterTestReboot()
            } finally { pending.finish() }
        }
    }
}
