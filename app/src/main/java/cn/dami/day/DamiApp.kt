package cn.dami.day

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

val Context.dami get() = applicationContext as DamiApp

class NeedsDecision(val reason:String,val restore:Boolean=false):Exception()
class DamiApp : Application() {
    val prefs by lazy { getSharedPreferences("family",Context.MODE_PRIVATE) }
    val ledger by lazy { Ledger(this) }
    val reminders by lazy { Reminders(this) }
    internal val phoneSetup by lazy { PhoneSetup(this) }
    internal val powerSetup by lazy { PowerSetup(this) }
    val scope = CoroutineScope(SupervisorJob()+Dispatchers.IO)
    val version=MutableStateFlow(0)
    val busy=MutableStateFlow(false)
    val issue=MutableStateFlow("")
    val outingUntil=MutableStateFlow(0L)
    private val syncLock=Mutex()
    private val network by lazy {getSystemService(ConnectivityManager::class.java)}
    private var reconnect:Job?=null
    val role get() = Role.from(prefs.getString("role",null))
    val space get() = prefs.getString("space","local") ?: "local"
    val linked get() = space!="local"
    val alerts get() = prefs.getBoolean("alerts",false)
    val lastSync get() = prefs.getLong("lastSync",0L)
    val partial get() = prefs.getBoolean("partial",false)
    val route get() = prefs.getString("route","") ?: ""
    val homeOnly get() = route=="home"
    val dual get() = route=="dual"
    val lastAway get() = prefs.getBoolean("away",false)
    private fun flag(name:String)="$name:$space/${role?.code}"
    val enabledDiaper get() = prefs.getBoolean(flag("checkDiaper"),true)
    val repeatFeed get() = prefs.getBoolean(flag("repeat"),false)
    val muted get() = prefs.getStringSet(flag("muted"),emptySet()).orEmpty()
    // On a 1.0 upgrade, retain old device-wide switches only for the active identity.
    internal fun migrateFlags() {
        if(prefs.getBoolean("scopedFlags",false))return
        prefs.edit().apply {
            if(role!=null) {
                if(!prefs.contains(flag("checkDiaper"))) putBoolean(flag("checkDiaper"),prefs.getBoolean("checkDiaper",true))
                if(!prefs.contains(flag("repeat"))) putBoolean(flag("repeat"),prefs.getBoolean("repeat",false))
                if(!prefs.contains(flag("muted"))) putStringSet(flag("muted"),prefs.getStringSet("muted-"+role?.code,emptySet()).orEmpty().toSet())
            }
            putBoolean("scopedFlags",true)
            remove("checkDiaper"); remove("repeat")
            Role.entries.forEach{remove("muted-"+it.code)}
        }.apply()
    }
    fun extraReturn(day:java.time.LocalDate) = role==Role.CAREONE && prefs.getString(flag("extraReturn"),"")==day.toString()
    fun setExtraReturn(day:java.time.LocalDate,enabled:Boolean) {
        if(role!=Role.CAREONE || day!=now().toLocalDate())return
        prefs.edit().putString(flag("extraReturn"),if(enabled)day.toString() else "").apply()
        notifyChange()
        scope.launch { reminders.schedule() }
    }
    val stale get() = linked && (lastSync==0L || System.currentTimeMillis()-lastSync !in 0..20*60_000L)
    fun toggleReminder(kind: Kind, enabled: Boolean) {
        val updated=if(enabled) muted-kind.code else muted+kind.code
        prefs.edit().putStringSet(flag("muted"),updated).apply()
        notifyChange()
        scope.launch { reminders.schedule() }
    }

    override fun onCreate() {
        super.onCreate()
        if(LockedBoot.privateProcess(this) ||
            !getSystemService(android.os.UserManager::class.java).isUserUnlocked) return
        LockedBoot.handOff(this)
        migrateFlags()
        issue.value=prefs.getString("syncIssue","").orEmpty()
        reminders.createChannel()
        phoneSetup.refresh()
        scope.launch {
            val f=java.io.File(cacheDir,"pair/family.jpg")
            if(f.exists() && System.currentTimeMillis()-f.lastModified()>60*60_000L) f.delete()
        }
        if(role!=null) {
            periodic()
            scope.launch { reminders.schedule() }
        }
        // The process may be asleep on the way home. WorkManager and opening the app
        // remain independent fallbacks, including on wireless networks without internet.
        runCatching {
            network.registerDefaultNetworkCallback(object: ConnectivityManager.NetworkCallback() {
                override fun onAvailable(n:Network) { networkChanged() }
                override fun onLost(n:Network) { networkChanged() }
            })
        }
    }
    private fun mobileOnly():Boolean = runCatching {
        val caps=network.getNetworkCapabilities(network.activeNetwork) ?: return@runCatching false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }.getOrDefault(false)

    @Synchronized private fun networkChanged() {
        if(!linked) return
        reconnect?.cancel()
        reconnect=scope.launch {
            delay(1100)
            if(linked && !busy.value) sync()
        }
    }
    fun unconfirmed(ns:String,date:java.time.LocalDate,stats:DayStats):List<FeedPair> {
        val saved=prefs.getStringSet("distinct:$ns/$date",emptySet()).orEmpty()
        return stats.nearFeeds.filterNot{it.key in saved}
    }
    fun confirmSeparate(pair:FeedPair) {
        val key="distinct:$space/"+pair.second.day
        prefs.edit().putStringSet(key,prefs.getStringSet(key,emptySet()).orEmpty()+pair.key).apply()
        afterWrite()
    }
    private fun pendingDiscussion(ns:String):Boolean {
        val d=now().toLocalDate()
        val stats=DayStats(ledger.day(ns,d),ledger.day(ns,d.minusDays(1)))
        return stats.ambiguousHands.isNotEmpty() || unconfirmed(ns,d,stats).isNotEmpty()
    }
    fun caution():String {
        val ns=space
        return when {
            ledger.conflicts(ns).isNotEmpty() || pendingDiscussion(ns) ->
                "。有记录待核对，先问家人。"
            !linked -> ""
            partial || ledger.position(ns).more -> "。记录还没补齐，先问家人。"
            issue.value.isNotEmpty() || busy.value || stale || ledger.count(ns)>0 ->
                "。可能没收到家人的改动，先问一声。"
            else -> ""
        }
    }
    fun notifyChange() { version.update { it+1 } }
    private fun periodic() {
        val manager=WorkManager.getInstance(this)
        if(linked || alerts) {
            manager.enqueueUniquePeriodicWork("dami-refresh",ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<RefreshWorker>(15,TimeUnit.MINUTES).build())
        } else manager.cancelUniqueWork("dami-refresh")
    }
    private fun arrangePush(seconds:Long=10) {
        val wifi=homeOnly && mobileOnly()
        val retry=OneTimeWorkRequestBuilder<RefreshWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(
                if(wifi) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .setInitialDelay(seconds,TimeUnit.SECONDS).build()
        WorkManager.getInstance(this).enqueueUniqueWork("dami-push",ExistingWorkPolicy.REPLACE,retry)
    }
    fun setFlag(name: String,value: Boolean) {
        val edit=prefs.edit().putBoolean(flag(name),value)
        if(name=="alerts") edit.putBoolean("alerts",value)
        edit.apply()
        if(name=="alerts") {
            if(!value) reminders.clear()
            phoneSetup.refresh()
            periodic()
        }
        notifyChange()
        scope.launch { reminders.schedule() }
    }
    private fun checkSwitch(next:String,keep:Boolean) {
        if(keep || !linked || next==space) return
        val total=ledger.outstanding(space)
        val pending=ledger.count(space)
        if(total>0) throw NeedsDecision("当前身份还有 $pending 条没传完、${total-pending} 条待核对。换了身份，原记录仍在这台手机，要用原来的家庭码回来继续。可先返回同步或加密导出。")
    }
    private fun setProfile(r: Role, c: Connection?) {
        val sealed=c?.let { Vault.seal(it.code()) }
        val next=c?.space ?: "local"
        val same=next==space && role==r
        val savedAlerts=if(same) alerts else prefs.getBoolean("alerts:$next/${r.code}",r.carer)
        if(!same) {
            reminders.clear()
            if(outingUntil.value>0L) OutingService.stop(this)
        }
        val oldRole=role
        val oldSpace=space
        val oldAlerts=alerts
        prefs.edit().apply {
            if(oldRole!=null) putBoolean("alerts:$oldSpace/${oldRole.code}",oldAlerts)
            putString("role",r.code)
            putString("space",next)
            putString("code",sealed)
            putString("family",c?.family)
            putBoolean("alerts",savedAlerts)
            putString("route",when {c==null->""; c.dual->"dual"; c.homeOnly->"home";else->"public"})
            putBoolean("away",false)
            putBoolean("partial",c!=null)
            putString("syncIssue","")
            putLong("lastSync",0L)
        }.commit()
        issue.value=""
        phoneSetup.refresh()
        periodic()
        notifyChange()
        reminders.schedule()
    }
    suspend fun local(r: Role,keep:Boolean=false) = withContext(Dispatchers.IO) {
        syncLock.withLock {checkSwitch("local",keep);setProfile(r,null)}
    }

    /** Pair without ever submitting an old queue as the wrong person. A recovery or a
     * first import is reconciled against a full copy, never a partially received page. */
    suspend fun join(c: Connection, import: Boolean, keep:Boolean=false, recover:Boolean=false):ImportReport? =
        withContext(Dispatchers.IO) {
        val report=syncLock.withLock {
            val hello=FamilyApi.routed(c.copy(family=""),Changes(0,emptyList()),false,mobileOnly(),false)
            val first=hello.first
            val joined=c.copy(family=first.family)
            val target=joined.space
            checkSwitch(target,keep)
            val pos=ledger.position(target)
            val restored=first.epoch!=pos.epoch
            if(restored && first.epoch.isEmpty()) throw Message("检测到旧服务或旧备份，请先让家人检查电脑上的版本。")
            if(restored && !recover && (pos.cursor!=0L || ledger.count(target,false)>0))
                throw NeedsDecision("电脑从备份恢复过。会重新下载全部记录，旧手机和电脑不同的可编辑记录会留下来逐条核对。",true)
            if(import && ledger.conflicts("local").isNotEmpty()) throw Message("请先在本机模式核对有分歧的记录，再带入家庭。")
            if(restored || import) {
                var page=first
                val snapshot=page.items.toMutableList()
                while(page.more) {
                    ensureActive()
                    page=FamilyApi.routed(joined,Changes(page.cursor,emptyList(),first.epoch),
                        false,mobileOnly(),hello.second).first
                    snapshot.addAll(page.items)
                }
                if(restored) ledger.replaceAfterRestore(target,c.role,Position(page.cursor,page.epoch),snapshot)
                else {
                    if(page.cursor<pos.cursor) throw Message("电脑上的进度较旧，请先核对备份。")
                    ledger.accept(target,page.copy(items=snapshot))
                }
            }
            val receipt=if(import) ledger.importLocal(target,c.role) else null
            setProfile(c.role,joined)
            receipt
        }
        sync()
        report
    }
    suspend fun importPhone(space:String,who:Role,entries:PhoneBatch):ImportReport = withContext(Dispatchers.IO) {
        syncLock.withLock {
            if(space!=this@DamiApp.space || role!=who) throw Message("身份有变化，请重新选择文件。")
            if(linked && (partial || ledger.position(space).more || lastSync==0L && issue.value.isNotEmpty()))
                throw Message("请等家庭记录下载完，再导入旧手机上的记录。")
            ledger.importEntries(space,who,entries)
        }
    }
    fun afterWrite() {
        notifyChange()
        scope.launch {
            reminders.schedule()
            if(linked) {
                arrangePush()
                sync()
            }
        }
    }
    fun syncResult():String = when {
        issue.value!="" -> issue.value
        partial -> "记录还没补齐，稍后再看。"
        else -> "还有分歧，请先跟家人核对。"
    }
    private fun failure(text:String){
        issue.value=text
        prefs.edit().putString("syncIssue",text).apply()
    }
    suspend fun sync(fast: Boolean=false): Boolean = withContext(Dispatchers.IO) {
        if(!linked) return@withContext true
        if(fast) {
            if(!syncLock.tryLock()) return@withContext false
        } else syncLock.lock()
        if(!linked) {
            syncLock.unlock()
            return@withContext true
        }
        val oldIssue=issue.value
        val wasPartial=partial
        val wasStale=stale
        busy.value=true
        var changed=false
        try {
            val active=space
            val encrypted=prefs.getString("code",null) ?: throw Message("请用自己的家庭码重新连接。")
            val conn=Connection.parse(Vault.read(encrypted)).copy(family=prefs.getString("family","")!!)
            require(conn.space==active)
            var pages=0
            var more:Boolean
            do {
                ensureActive()
                val batch=ledger.batch(active)
                val (result,away)=FamilyApi.routed(conn,batch,fast,mobileOnly(),lastAway)
                ledger.accept(active,result)
                changed=changed || result.items.isNotEmpty() || result.acknowledgements.isNotEmpty()
                more=result.more || ledger.count(active)>0
                prefs.edit().putBoolean("partial",more).putBoolean("away",away)
                    .putString("route",when{conn.dual->"dual";conn.homeOnly->"home";else->"public"}).apply()
                pages++
                if(more) notifyChange()
            } while (!fast && pages<100 && more)
            failure("")
            if(more) {
                arrangePush(1)
                false
            } else {
                val complete=ledger.outstanding(active)==0 &&
                    !pendingDiscussion(active)
                if(complete) prefs.edit().putLong("lastSync",System.currentTimeMillis()).apply()
                complete
            }
        } catch(e:CancellationException) {
            throw e
        } catch(e:Exception) {
            failure((e as? Message)?.userText ?: "暂时连不上家人，记录先留在本机。")
            false
        } finally {
            busy.value=false
            syncLock.unlock()
            if(changed || oldIssue!=issue.value || wasPartial!=partial || wasStale!=stale) reminders.schedule()
            notifyChange()
        }
    }
}

class RefreshWorker(context: Context,params: WorkerParameters): CoroutineWorker(context,params) {
    override suspend fun doWork(): Result {
        val app=applicationContext.dami
        val ok=app.sync()
        app.reminders.schedule()
        return if(!ok && runAttemptCount<4 && app.linked && app.ledger.count(app.space)>0) Result.retry() else Result.success()
    }
}
