package cn.dami.day

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import java.time.*

class MainActivity : ComponentActivity() {
    val reader by lazy { Reader(applicationContext) }
    private var request by mutableStateOf<Intent?>(null)
    var foregroundTurn by mutableIntStateOf(0)
        private set
    private fun Intent.opensCard() = action == OPEN_CUE || action == OPEN_SETUP
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if(intent.opensCard() && savedInstanceState==null) request=intent
        setContent { FamilyTheme { Root(this,request) { request=null } } }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if(intent.opensCard()) request=intent
    }
    override fun onResume() {
        super.onResume()
        dami.powerSetup.check()
        dami.reminders.visible=true
        foregroundTurn++
        dami.notifyChange()
        dami.scope.launch { dami.reminders.schedule() }
    }
    override fun onPause() {
        reader.stop()
        dami.reminders.visible=false
        super.onPause()
    }
}

sealed interface Sheet {
    data class Edit(val kind: Kind, val day: LocalDate, val old: Entry?=null, val extra:Boolean=false, val quick:Boolean=false): Sheet
    data object Foods: Sheet
    data object Ask: Sheet
    data class More(val day: LocalDate): Sheet
    data class Guide(val item: Topic): Sheet
    data object Connect: Sheet
    data object Identities: Sheet
    data object Alerts: Sheet
    data object Setup: Sheet
    data object PowerSetup: Sheet
    data object ClockPlan: Sheet
    data object Conflicts: Sheet
    data object Visits: Sheet
    data object Week: Sheet
    data object Away: Sheet
    data object Transfer: Sheet
    data object Hands: Sheet
    data class Feeds(val day:LocalDate): Sheet
    data class Switch(val role:Role,val reason:String): Sheet
    data class Receipt(val report:ImportReport,val pairing:Boolean): Sheet
}
private fun Sheet?.isGuide()=this==Sheet.Setup || this==Sheet.PowerSetup
private fun Sheet?.hasDraft()=this==Sheet.Ask || this is Sheet.Edit || this==Sheet.Foods || this==Sheet.ClockPlan ||
    this==Sheet.Conflicts || this==Sheet.Connect || this==Sheet.Transfer

data class Snapshot(
    val today: Timeline, val history: Timeline, val week: List<Entry>, val visits: List<Entry>,
    val clashes: List<Row>, val pending: Int, val next: Cue?, val planRow: Entry?, val localCount: Int, val rings: List<Cue>,
    val otherQueues: List<Pair<Role,Int>>, val incomplete:Boolean, val space:String, val owner:Role?,
    val near:List<FeedPair>, val historyNear:List<FeedPair>
) { val needsReview get() = clashes.isNotEmpty() || near.isNotEmpty() || today.stats.ambiguousHands.isNotEmpty() }
fun DamiApp.snapshot(date: LocalDate, selected: LocalDate): Snapshot {
    val ns=space
    val owner=role
    val row=ledger.planRow(ns)
    val plan=Plan.decode(row?.detail)
    val week=ledger.range(ns,date.minusDays(6),date)
    val today=Timeline(date,week.filter{it.day==date},plan,week)
    val history=if(selected==date) today else Timeline(selected,ledger.day(ns,selected),plan,ledger.day(ns,selected.minusDays(1)),ledger.day(ns,selected.plusDays(1)))
    return Snapshot(today,history,
        week,ledger.appointments(ns),ledger.conflicts(ns),ledger.count(ns),reminders.next(),row,ledger.localTotal(),if(alerts) reminders.todayCues(date) else emptyList(),
        ledger.otherQueues(ns),partial || ledger.position(ns).more,ns,owner,
        unconfirmed(ns,date,today.stats),unconfirmed(ns,selected,history.stats))
}

@Stable
class Ui(val activity: MainActivity,val scope: CoroutineScope) {
    val app=activity.dami
    var tab by mutableIntStateOf(0)
    var reading by mutableStateOf<List<CarePage>>(emptyList())
    fun read(page:CarePage) {
        activity.reader.stop()
        reading=if(page in reading) reading.take(reading.indexOf(page)+1) else reading+page
    }
    fun exitBook() {
        activity.reader.stop()
        reading=emptyList()
    }
    fun popPage() {
        activity.reader.stop()
        reading=reading.dropLast(1)
    }
    fun extraMeal(day:LocalDate=today) {
        if(who.carer)open(Sheet.Edit(Kind.NOTE,day,extra=true))
    }
    var sheet by mutableStateOf<Sheet?>(null)
    var picked by mutableStateOf<LocalDate?>(null)
    var time by mutableStateOf(now())
    var data by mutableStateOf<Snapshot?>(null)
    val info get() = requireNotNull(data)
    val today get()=time.toLocalDate()
    val who get()=app.role ?: Role.CAREONE
    var askNotifications: ()->Unit = {}
    fun open(which: Sheet) { if(reading.isNotEmpty())activity.reader.stop();sheet=which }
    fun close() { activity.reader.stop(); sheet=null }
    fun edit(kind: Kind,day: LocalDate=today,old: Entry?=null,quick:Boolean=false) {
        if(old!=null && (old.kind!=kind || old.day!=day))return
        val plan=listOf(info.today,info.history).firstOrNull{it.day==day}
        if(plan==null && kind.scheduled && old==null){app.notifyChange();return}
        if(day!=today && kind!=Kind.VISIT) picked=day
        open(Sheet.Edit(kind,day,old ?: plan?.record(kind),quick=quick))
    }
    fun show(message: String) = activity.runOnUiThread {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    }
    fun go(intent: Intent) {
        try { activity.startActivity(intent) } catch(_:Exception) {
            try {activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+activity.packageName)))}
            catch(_:Exception) { show("请在系统设置里找到「小芽日记」。") }
        }
    }
    fun later(kind: Kind,source:String?=null) {
        if(!app.alerts || !app.reminders.canShow()) { open(Sheet.Alerts);return }
        scope.launch {
            val ok=withContext(Dispatchers.IO) { app.reminders.snooze(kind,today,source) }
            show(if(ok) "好，10 分钟后再提醒" else "这一项已过、已记或已关闭提醒")
        }
    }
    fun profile(role: Role, keep:Boolean=false) {
        scope.launch {
            try {
                app.local(role,keep)
                exitBook(); tab=0; picked=null
                sheet=if(app.phoneSetup.suggestOnOpen()) Sheet.Setup else null
            } catch(e:NeedsDecision) { open(Sheet.Switch(role,e.reason)) }
        }
    }
    fun syncNow() {
        scope.launch {show(if(app.sync()) "已和家人同步" else app.syncResult())}
    }
}

@Composable fun Root(activity: MainActivity, incoming: Intent?, clearIntent: () -> Unit) {
    val app=activity.dami
    val scope=rememberCoroutineScope { Dispatchers.Main.immediate }
    // Only the guide location is saved here. Returning from a vendor panel or
    // rotating the phone shouldn't lose one's place or store any form contents.
    val ui=rememberSaveable(saver=Saver<Ui,String>(
        save={ when(it.sheet) {
            Sheet.Setup -> "setup/"+it.app.role?.code
            Sheet.PowerSetup -> "power/"+it.app.role?.code
            else -> null
        } },
        restore={ saved -> Ui(activity,scope).apply {
            if (app.role!=null && saved.substringAfter('/')==app.role?.code) {
                sheet=if(saved.startsWith("power/")) Sheet.PowerSetup else Sheet.Setup
            }
        } }
    )) { Ui(activity,scope) }
    val version by app.version.collectAsStateWithLifecycle(context=Dispatchers.Main.immediate)
    val popup by app.reminders.popup.collectAsStateWithLifecycle(context=Dispatchers.Main.immediate)
    val notify=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){
        app.notifyChange()
        if(it && app.reminders.canShow()) ui.show("手机通知已允许")
    }
    ui.askNotifications={
        if (Build.VERSION.SDK_INT>=33 && !app.reminders.permission() && (!app.prefs.getBoolean("asked",false) ||
                activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            app.prefs.edit().putBoolean("asked",true).apply()
            notify.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else ui.go(app.reminders.settings())
    }
    val profile=remember(version) { app.role to app.space }
    val who=profile.first
    val sameIdentity=ui.data?.let{ it.space==profile.second && it.owner==who }==true
    val ready=sameIdentity && ui.info.today.day==ui.today
    // Only the first clean home screen in a foreground visit may auto-open a guide.
    // Never steal a notification tap, a draft, a scan or a reader session.
    var checkedTurn by remember { mutableIntStateOf(0) }
    val turn=activity.foregroundTurn
    LaunchedEffect(turn,ready) {
        if(!ready || checkedTurn==turn) return@LaunchedEffect
        checkedTurn=turn
        if(ui.sheet.isGuide()) return@LaunchedEffect
        app.phoneSetup.refresh()
        if(incoming==null && ui.tab==0 && ui.sheet==null && ui.reading.isEmpty() &&
            popup==null && app.phoneSetup.suggestOnOpen()) ui.open(Sheet.Setup)
    }
    // A routine cue must not interrupt the emergency steps, stop their narration, or take
    // over the dial button. The system notification is still posted. Retain valid cues.
    val emergency=ui.reading.lastOrNull() in setOf(CarePage.HELP,CarePage.ALLERGY)
    DisposableEffect(emergency) {
        app.reminders.overlay.protectedPage=emergency
        onDispose { app.reminders.overlay.protectedPage=false }
    }
    val livePopup=popup?.takeIf { it.day==ui.today && it.until>=System.currentTimeMillis() }
    LaunchedEffect(popup?.token,emergency,livePopup?.token) {
        if(popup!=null && livePopup==null)app.reminders.dismiss(popup?.token)
        else if(!emergency && livePopup!=null && ui.reading.isNotEmpty())activity.reader.stop()
    }
    LaunchedEffect(profile) {
        ui.exitBook()
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                while (isActive) { ui.time=now();delay(15_000L) }
            }
            if(app.linked) launch {
                while(isActive){ app.sync(); delay(10_000L) }
            }
        }
    }
    val date=ui.today
    val panelDay=when(val panel=ui.sheet) {
        is Sheet.More -> panel.day
        is Sheet.Edit -> panel.day.takeIf{panel.kind!=Kind.VISIT}
        else -> null
    }
    val selected=panelDay ?: ui.picked ?: date
    LaunchedEffect(version,date,selected,ui.time.minOfDay()) {
        val updated=withContext(Dispatchers.IO) { app.snapshot(date,selected) }
        withContext(Dispatchers.Main.immediate) { ui.data=updated }
    }
    LaunchedEffect(incoming,ready) {
        if(incoming?.action==OPEN_SETUP && ready) {
            if(ui.sheet==null && ui.reading.isEmpty() && popup==null && app.phoneSetup.suggest()) {
                ui.open(Sheet.Setup)
            }
            clearIntent()
            return@LaunchedEffect
        }
        if(incoming!=null && ready && who!=null) {
            if(emergency || ui.sheet.hasDraft()) {
                // The system also delivers a PendingIntent when an alert is tapped while
                // the app is in the background. Leave unsaved text and decisions untouched.
                val key=incoming.getStringExtra("cue_token")
                val dateAtTap=ui.today
                val ns=app.space
                if(key!=null)app.scope.launch {app.reminders.revisit(key,dateAtTap,ns)}
                if(!emergency)ui.show("先保留正在填写的内容，稍后可从首页查看提醒。")
                clearIntent()
                return@LaunchedEffect
            }
            ui.exitBook()
            ui.tab=0
            app.reminders.dismiss(incoming.getStringExtra("cue_token"))
            val kind=Kind.entries.firstOrNull{it.code==incoming.getStringExtra("kind")}
            if(incoming.getStringExtra("day")==ui.today.toString() && kind!=null) {
                when(kind) {
                    Kind.NOTE -> if(ui.app.alerts) ui.open(Sheet.Alerts) else ui.open(Sheet.Away)
                    Kind.HAND -> ui.open(Sheet.Hands)
                    Kind.VISIT -> ui.open(Sheet.Visits)
                    else -> ui.edit(kind)
                }
            }
            clearIntent()
        }
    }
    BackHandler(enabled=ui.sheet==null && (ui.reading.isNotEmpty() || ui.tab!=0)) {
        if(ui.reading.isNotEmpty())ui.popPage() else ui.tab=0
    }
    Box(Modifier.fillMaxSize().background(Paper).safeDrawingPadding(),contentAlignment=Alignment.TopCenter) {
        when {
            !ready -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            who==null -> Welcome(ui)
            else -> Column(Modifier.widthIn(max=620.dp).fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val reading=ui.reading.lastOrNull()
                    if(reading!=null) key(reading) { CareReader(ui,reading) }
                    else when(ui.tab) {
                        0 -> Home(ui,version)
                        1 -> History(ui)
                        2 -> Notebook(ui)
                        else -> SettingsScreen(ui,version)
                    }
                }
                if(!emergency) Tabs(ui)
            }
        }
    }
    if(sameIdentity) {
        val sheet=ui.sheet
        if(sheet.isGuide() && who!=null) PhoneSetupDialog(ui,version)
        else if(sheet!=null) key(sheet) { Panels(ui,sheet,version) }
        if(!emergency && livePopup!=null && (sheet==null || sheet.hasDraft() || sheet.isGuide()))
            ReminderDialog(ui,livePopup,preserveForm=sheet.hasDraft())
    }
}

@Composable fun Tabs(ui: Ui) {
    val tabs=listOf("今天" to Icons.Rounded.WbSunny,"记录" to Icons.Rounded.History,
        "照护本" to Icons.AutoMirrored.Rounded.MenuBook,"家人" to Icons.Rounded.PeopleAlt)
    Rule()
    Row(Modifier.fillMaxWidth().background(White).padding(6.dp,6.dp)) {
        tabs.forEachIndexed { index,(title,icon) ->
            val chosen=(if(ui.reading.isEmpty())ui.tab else 2)==index
            Column(Modifier.weight(1f).clip(RoundedCornerShape(17.dp))
                .background(if(chosen) LightMint else White).clickable { ui.exitBook();ui.tab=index; if(index==1) ui.picked=null }
                .padding(4.dp,7.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                Pic(icon,if(chosen) Pine else Muted,25)
                Words(title,15,if(chosen) Pine else Muted,chosen,center=true)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun Panels(ui: Ui,sheet: Sheet,version: Int) {
    val state=rememberModalBottomSheetState(skipPartiallyExpanded=true)
    ModalBottomSheet(onDismissRequest={ui.close()},sheetState=state,containerColor=White,dragHandle=null) {
        Column(Modifier.fillMaxWidth().heightIn(max=LocalConfiguration.current.screenHeightDp.dp*0.92f)
            .statusBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal=20.dp)) {
            Gap(14)
            when(sheet) {
                is Sheet.Edit -> EntryForm(ui,sheet)
                is Sheet.More -> AddMenu(ui,sheet.day)
                is Sheet.Guide -> GuideContent(ui,sheet.item)
                Sheet.Foods -> FoodSettings(ui)
                Sheet.Ask -> key(ui.who,ui.app.space) { AskTeacher(ui) }
                Sheet.Connect -> Connect(ui)
                Sheet.Identities -> Identities(ui)
                Sheet.Alerts -> AlertSettings(ui,version)
                Sheet.Setup, Sheet.PowerSetup -> Unit // Centered, scrollable dialog above.
                Sheet.ClockPlan -> PlanSettings(ui)
                Sheet.Conflicts -> Conflicts(ui)
                Sheet.Visits -> Visits(ui)
                Sheet.Week -> WeekSummary(ui)
                Sheet.Away -> Away(ui)
                Sheet.Transfer -> Transfer(ui)
                Sheet.Hands -> Hands(ui)
                is Sheet.Feeds -> FeedReview(ui,sheet.day)
                is Sheet.Switch -> SwitchPrompt(ui,sheet)
                is Sheet.Receipt -> Receipt(ui,sheet)
            }
            Gap(28)
        }
    }
}
@Composable fun SheetTitle(ui: Ui,title: String) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Words(title,24,Ink,true,Modifier.weight(1f))
        XButton {ui.close()}
    }
    Gap()
}
@Composable fun ReminderDialog(ui: Ui,c: Cue,preserveForm:Boolean=false) {
    fun dismiss(){ui.app.reminders.dismiss(c.token)}
    AlertDialog(onDismissRequest={dismiss()},containerColor=White,
        title={ Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally) {
            Mascot(112.dp); Words(ui.who.label+"，"+c.message,23,Ink,true,center=true)
        } },
        text={ Words(c.job,19,Muted,modifier=Modifier.fillMaxWidth(),center=true) },
        confirmButton={
            Big(if(c.kind==Kind.NOTE || preserveForm) "知道啦" else "去看看") {
                dismiss()
                if(preserveForm)return@Big
                when(c.kind) {
                    Kind.VISIT -> ui.open(Sheet.Visits)
                    Kind.NOTE -> Unit
                    Kind.HAND -> ui.open(Sheet.Hands)
                    else -> ui.edit(c.kind)
                }
            }
        },
        dismissButton={ if((c.kind.scheduled || c.kind==Kind.DIAPER) && (!preserveForm || (ui.app.alerts && ui.app.reminders.canShow()))) Link("10 分钟后") { dismiss();ui.later(c.kind,c.token) } })
}
