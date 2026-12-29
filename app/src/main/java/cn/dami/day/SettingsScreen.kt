package cn.dami.day

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import java.time.Instant
import java.time.LocalDate

@Composable fun SettingsScreen(ui: Ui,version: Int) {
    val app=ui.app
    val info=ui.info
    val who=ui.who
    val busy by app.busy.collectAsStateWithLifecycle(context=Dispatchers.Main.immediate)
    val err by app.issue.collectAsStateWithLifecycle(context=Dispatchers.Main.immediate)
    val ring=remember(version) {app.reminders.canShow() && app.alerts}
    val largeCard=remember(version) {app.reminders.overlay.enabled()}
    val upcoming=info.next
    val restricted=remember(version) { app.alerts && app.powerSetup.check().system.restricted==true }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=18.dp)) {
        Head("我的家人","这台手机是"+who.label+"在用")
        Block(bg=LightMint) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Words(if(app.linked) "家庭记录 · "+syncLabel(ui,err) else "现在只存在本机",21,Pine,true)
                    if(!app.linked) Words("连接后，全家能看记录。",16,Muted)
                }
                Mascot(76.dp)
            }
            Gap()
            if(app.linked) {
                Words(lastContact(app),16,Pine,true)
                if(err.isNotBlank()) Words(err,16,Brick,true)
                if(info.pending>0) Words("还有 ${info.pending} 条记录待同步",16,Earth,true)
                Gap(13)
                Big(if(busy) "正在同步…" else "立即同步",Modifier.fillMaxWidth(),Icons.Rounded.Sync,enabled=!busy){
                    ui.syncNow()
                }
            } else Big("用家庭码连接",Modifier.fillMaxWidth(),Icons.Rounded.Link) {ui.open(Sheet.Connect)}
        }
        Gap()
        if(info.today.stats.ambiguousHands.isNotEmpty()) {HandBanner(ui);Gap()}
        if(info.near.isNotEmpty()) {FeedBanner(ui,ui.today);Gap()}
        if(info.otherQueues.isNotEmpty()) {
            Block(bg=LightGold,pad=14,action={ ui.open(Sheet.Connect) }) {
                Words("原身份还有记录没处理  ›",18,Earth,true)
                Words(info.otherQueues.joinToString("、"){ it.first.label+" "+it.second+" 条" }+"。用原家庭码回来同步或核对。",16,Ink)
            };Gap()
        }
        if(info.clashes.isNotEmpty()) {
            Block(bg=Peach,pad=0){
                NextRow("有 ${info.clashes.size} 条记录要核对","请和家人商量保留哪份",Icons.Rounded.Difference){ui.open(Sheet.Conflicts)}
            }
            Gap()
        }
        Block(pad=0) {
            NextRow("提醒设置",when {
                restricted -> "后台受限，锁屏可能收不到"
                !ring -> "提醒未开"
                !app.reminders.precise() -> "定时权限未开"
                largeCard -> "大弹窗已开 · 可试弹"
                else -> "通知已开 · 可开大弹窗"
            },Icons.Rounded.NotificationsActive){ui.open(Sheet.Alerts)}
            Rule()
            NextRow("出门前看一下",when {
                !ring && app.linked -> "提醒未开 · 可离线打卡"
                app.dual -> "家里 Wi-Fi 和外出连接"
                app.homeOnly -> "家里 Wi-Fi · 出门可离线打卡"
                app.linked -> "查看同步情况与提醒"
                else -> if(ring) "仅本机 · 按手机时间提醒" else "仅本机 · 提醒未开"
            },Icons.AutoMirrored.Rounded.DirectionsWalk){ui.open(Sheet.Away)}
            Rule()
            NextRow("家里常吃的食材","",Icons.Rounded.Restaurant){ui.open(Sheet.Foods)}
            Rule()
            NextRow("调整作息时间","",Icons.Rounded.Schedule){ui.open(Sheet.ClockPlan)}
            Rule()
            NextRow("切换身份",who.label+" · "+(if(app.linked) "家庭模式" else "本机模式"),Icons.Rounded.SwitchAccount){ui.open(Sheet.Identities)}
            Rule()
            NextRow("换手机与备份","",Icons.Rounded.PhoneAndroid){ui.open(Sheet.Transfer)}
            if(app.linked) {Rule();NextRow("重新连接家庭","",Icons.Rounded.Link){ui.open(Sheet.Connect)}}
        }
        Gap(14)
        if(upcoming!=null && ring) {
            Block(bg=LightGold) {
                Words("下一条提醒",16,Earth,true);Gap(5)
                val at=Instant.ofEpochMilli(upcoming.at).atZone(china)
                val date=when(at.toLocalDate()) {
                    ui.today -> "今天"
                    ui.today.plusDays(1) -> "明天"
                    else -> "${at.monthValue}月${at.dayOfMonth}日"
                }
                Words(date+" "+clock(at.minOfDay())+"  "+upcoming.kind.title,19,Ink,true)
                Gap(5);Words(upcoming.job,16,Muted)
            }
            Gap(14)
        }
        if (app.linked) Words("网络不好时，先问家人有没有做过。",16,Muted)
        Gap(10)
        val installed=remember(app) { app.packageManager.getPackageInfo(app.packageName,0).versionName.orEmpty() }
        Words("小芽日记  "+installed+"  ·  按北京时间安排",15,Muted)
        Gap(24)
    }
}

@Composable fun Identities(ui: Ui) {
    SheetTitle(ui,"这台手机谁在用？")
    if(ui.app.linked) {
        Tip("每个人都有自己的家庭码。换成本机模式后，家庭记录仍会保留在原来的家庭里。")
        Gap();Big("换一个家庭码",Modifier.fillMaxWidth()){ui.open(Sheet.Connect)}
        Gap()
        if(ui.info.pending>0 || ui.info.clashes.isNotEmpty()) {
            Tip("这台手机有记录还没同步或核对。先处理好，避免留下漏记。",true);Gap()
        }
        Section("切换到本机模式")
    } else {
        Words("照护者可以打卡，管理甲、管理乙和观察员默认安静查看。",16,Muted);Gap()
    }
    Block(bg=Paper,pad=10){ Roles(ui) }
}

@Suppress("DEPRECATION")
@Composable fun Connect(ui: Ui) {
    val clip=LocalClipboardManager.current
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    val invitation=remember(code){ runCatching{Connection.parse(code)}.getOrNull() }
    var import by remember(code) { mutableStateOf(false) }
    var keep by remember(code) { mutableStateOf(false) }
    var recover by remember(code) { mutableStateOf(false) }
    var decision by remember(code) {mutableStateOf<NeedsDecision?>(null)}
    val role=invitation?.role
    SheetTitle(ui,"连接家人")
    Words("把家里服务器生成的专属家庭码粘贴到这里。每个人用自己的那一条。",17,Muted)
    Gap()
    if(ui.app.linked && (ui.info.pending>0 || ui.info.clashes.isNotEmpty())) {
        Tip("这台手机还有 ${ui.info.pending} 条没上传、${ui.info.clashes.size} 条待核对。重连原身份可继续，换人前先处理。",true)
        Gap()
    }
    if(!loading) {
        Scan(ui){code=it;error=""}
        Gap(7)
        Words("只拍自己的一个码，在手机上识别，随后删除临时照片。也可以直接粘贴。",15,Muted)
        Gap(7)
    }
    OutlinedTextField(code,{code=it.take(700);error=""},Modifier.fillMaxWidth(),
        label={Words("家庭码",15,Muted)},singleLine=true,visualTransformation=PasswordVisualTransformation(),
        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),
        shape=RoundedCornerShape(15.dp),enabled=!loading)
    if(!loading) Link("从剪贴板粘贴"){code=clip.getText()?.text?.trim()?.take(700) ?: "";error=if(code=="") "请先复制家庭码" else ""}
    if(role!=null) {
        Tip("将以"+role.label+"的身份加入。请确认这是家里提供的服务器。")
        Words(invitation.url,15,Muted)
        if(invitation.dual) Words("外出连接  "+invitation.awayUrl,15,Muted)
        if(role.planner && ui.info.localCount>0) {
            Toggle(if(role.carer) "带上本机记录" else "带上本机预约和作息",
                if(role.carer) "用"+role.label+"的身份带上记录，接手只带自己的。原件保留在本机。"
                else "只带预约和作息。其他本机记录仍在原处，请由照护者核对。",import){import=it}
        }
    }
    if(error.isNotEmpty()){ Gap();Words(error,16,Brick,true) }
    Gap()
    if(decision!=null) {
        Tip(decision!!.reason,true)
        Gap()
        Soft("先返回处理",Modifier.fillMaxWidth()){ui.close();ui.tab=3}
        Gap()
    }
    val button=when {
        loading -> "正在连接…"
        decision?.restore==true -> "下载恢复后的记录，逐条核对"
        decision!=null -> "保留旧记录，再切换"
        else -> "连接家庭"
    }
    Big(button,Modifier.fillMaxWidth(),Icons.Rounded.Link,enabled=!loading) {
        if(invitation==null) {error="请从 DM1 或 DM2 开始整行复制。";return@Big }
        if(decision?.restore==true) recover=true else if(decision!=null) keep=true
        loading=true;error=""
        ui.scope.launch {
            try {
                val report=ui.app.join(invitation,import && invitation.role.planner,keep,recover)
                ui.picked=null;ui.tab=0
                ui.sheet=when {
                    report!=null -> Sheet.Receipt(report,true)
                    ui.app.phoneSetup.suggestOnOpen() -> Sheet.Setup
                    else -> null
                }
                ui.show(if(ui.app.issue.value=="") "已连接家庭，请看同步状态" else "已连接，稍后会重试同步")
            } catch(e:NeedsDecision) {
                decision=e
            } catch(e:CancellationException) {
                throw e
            } catch(e:Exception) {
                error=(e as? Message)?.userText ?: "暂时连不上，请确认服务器开着。家里版还要连同一个 Wi-Fi。"
            } finally { loading=false }
        }
    }
    Gap()
    Words("未连接时仍能在本机使用。家庭码能查看宝宝的记录，只给对应的家人。",15,Muted)
}

@Composable private fun OverlaySettings(ui: Ui,version:Int,notices:Boolean) {
    val overlay=ui.app.reminders.overlay
    val granted=remember(version){overlay.granted()}
    val active=granted && overlay.optedIn
    // Some system permission panels publish their result just after onResume.
    LaunchedEffect(granted,version) {
        delay(700)
        if(granted!=overlay.granted())ui.app.notifyChange()
    }
    Block(bg=if(active) LightMint else LightGold,pad=15) {
        if(granted) {
            Toggle("跨应用大弹窗","",active) { overlay.enable(it) }
        } else {
            Words("跨应用大弹窗",20,Ink,true)
            Gap(4)
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            Picture(Art.POP,52,false);GapW(10)
            Words(if(active) "亮屏弹小芽。锁屏或禁止弹窗时看通知。"
                else "在其他应用上方提醒，不读取画面。",17,Ink,modifier=Modifier.weight(1f))
        }
        if(!granted) {
            Gap(8)
            Words("选「小芽日记」→ 允许悬浮窗。",16,Earth)
            Gap(10)
            Big("去开大弹窗",Modifier.fillMaxWidth(),Icons.Rounded.PictureInPictureAlt) {
                overlay.enable(true)
                ui.go(overlay.accessPage())
            }
        } else if(active) {
            Gap(10)
            Big("试一下大弹窗",Modifier.fillMaxWidth(),Icons.Rounded.PictureInPictureAlt) {
                overlay.preview(ui.activity)
            }
            Gap(7)
            Words("试弹会回桌面，不会打卡。",16,Muted)
        }
        if (active && !notices) {
            Gap(6)
            Words(if(!ui.app.alerts) "这台手机的提醒还没开。目前只能试弹。"
                else "请同时允许手机通知，日常提醒才能在后台弹出。",16,Brick,true)
        }
    }
}

@Composable fun AlertSettings(ui: Ui,version: Int) {
    val app=ui.app
    val r=app.reminders
    val access=remember(version){r.noticeAccess()}
    val allowed=access!=NoticeAccess.PERMISSION
    val enabled=remember(version){r.canShow()}
    val precise=remember(version){r.precise()}
    val crossApp=remember(version){r.overlay.enabled()}
    val high=remember(version){r.headsUp()}
    val activeTrial=remember(version,ui.time) { r.activeTrial() }
    SheetTitle(ui,"小芽来提醒")
    Toggle(if(ui.who.carer) "每天提醒我" else "提醒我家里的预约","只改这台手机",app.alerts) {
        app.setFlag("alerts",it)
        if(it && !allowed) ui.askNotifications()
    }
    if(activeTrial!=null) RevealCareAnswer(activeTrial) { PendingTrial(r,activeTrial) }
    Soft("一步步设置提醒",Modifier.fillMaxWidth(),Icons.Rounded.Checklist) { ui.open(Sheet.Setup) }
    Gap(8)
    val power=remember(version) { app.powerSetup.check() }
    Soft("自启动与后台运行",Modifier.fillMaxWidth(),Icons.Rounded.BatteryChargingFull) { ui.open(Sheet.PowerSetup) }
    Gap(6)
    Words(power.brand.label+" · "+when {
        power.system.restricted==true -> "手机正在限制小芽后台运行"
        power.checked -> "后台三项已核对"
        else -> "还有项目没确认"
    },15,if(power.system.restricted==true) Brick else Muted)
    Gap(6)
    OverlaySettings(ui,version,enabled && app.alerts)
    Gap()
    Rule()
    if(app.alerts) {
        Gap(12)
        if(!enabled) {
            Tip(if(!allowed) "还差一步。手机弹出提示后，请点「允许」。" else "系统里的日常通知已关闭，请打开。",true)
            Gap(10)
            Big("允许手机通知",Modifier.fillMaxWidth(),Icons.Rounded.Notifications){
                if(!allowed) ui.askNotifications() else ui.go(r.settings(access==NoticeAccess.CHANNEL))
            }
        } else {
            Words("✓  手机通知已允许",17,Pine,true)
            Gap(8)
            if(!high) Tip("通知可能不弹横幅。请在系统里开启横幅、悬浮通知和声音。",true)
            if(activeTrial==null) Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Big("现在试响",Modifier.weight(1f),Icons.AutoMirrored.Rounded.VolumeUp){
                    ui.close();r.testNow()
                }
                Soft(if(crossApp) "10 秒试弹" else "锁屏测试",Modifier.weight(1f)){
                    r.testDelayed(lockTest=!crossApp)
                }
            }
            Link("设置横幅、声音和锁屏通知"){ui.go(r.settings(true))}
        }
        Gap(8)
        if(!precise) {
            Tip("定时权限已关，提醒可能晚到。改过权限请重开小芽。",true)
            Gap(9)
            Soft("去开定时权限",Modifier.fillMaxWidth(),Icons.Rounded.Alarm){ui.go(r.alarmSettings())}
        } else Words("✓  定时权限已开启",17,Pine,true)
        Gap()
        if(ui.who.carer) {
            Rule()
            if(ui.who==Role.CAREONE) Toggle("白天看看尿布","按最近一次换尿布的记录提醒",app.enabledDiaper){
                app.setFlag("checkDiaper",it)
            }
            Toggle("喝奶时再提醒一次","未打卡才会再提醒，先核对家人记录",app.repeatFeed){
                app.setFlag("repeat",it)
            }
            Rule()
            val today=ui.info.today
            var customizing by remember{mutableStateOf(false)}
            Section("今天的提醒",if(customizing) "收起" else "选提醒项目"){customizing=!customizing}
            if(customizing) {
                Words("只改这台手机。关掉的项目还在清单里，想记随时能记。",15,Muted)
                for(step in today.steps.filter{ui.who in it.ringFor}) {
                    Toggle(step.kind.title,step.job(ui.who),step.kind.code !in app.muted) {
                        app.toggleReminder(step.kind,it)
                    }
                }
                Rule()
            }
            val alerts=ui.info.rings
            if(alerts.isEmpty()) Words("今天没有更多日常提醒了。",16,Muted)
            if(alerts.isNotEmpty()) MoreInfo("看剩下的 ${alerts.size} 条提醒") {
                for(cue in alerts){
                    Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                        KindSpot(cue.kind,42);GapW(10)
                        Words(clock(Instant.ofEpochMilli(cue.at).atZone(china).minOfDay()),16,Pine,true)
                        GapW(10);Words(cue.job,16,Ink,modifier=Modifier.weight(1f))
                    }
                }
            }
            Gap()
        }
        MoreInfo("锁屏或重启后没收到？") {
            Words("先解锁一次，检查通知、勿扰和后台设置。锁屏显示由手机决定。",17)
            if(power.brand.vivoFamily){
                Gap(7);Words("下拉最近任务里的小芽卡片，显示已锁住就好。",17)
            }
            Gap(7); Words("点过「强行停止」或改过定时权限，请重新打开小芽。",17,Brick,true)
        }
        Gap()
    }
    if(ui.who.carer) {
        Toggle("自动提示我设置","不影响照护提醒",app.phoneSetup.automatic) {
            app.phoneSetup.automatic=it
        }
        Gap(6)
    }
    Big("知道了",Modifier.fillMaxWidth()){ui.close()}
}

@Composable fun PlanSettings(ui: Ui) {
    val old=remember{ui.info.planRow}
    var plan by remember{ mutableStateOf(Plan.decode(old?.detail)) }
    val writable=ui.who.planner
    val app=ui.app
    val space=remember{app.space}
    SheetTitle(ui,"调整作息时间")
    Tip(if(app.linked) "保存后会同步给家人。已记的实际时间优先，调整不会改掉旧记录。" else "这里改本机的参考时间，已记的实际时间优先。")
    Gap()
    fun duration(m: Int)=if(m%60==0) "${m/60} 小时" else "$m 分钟"
    @Composable fun NumberLine(title: String,value: Int,min: Int,max: Int,step: Int,asTime: Boolean=false,put: (Int)->Unit) {
        Column(Modifier.fillMaxWidth().padding(vertical=9.dp)) {
            Words(title,17,Ink,true)
            Row(verticalAlignment=Alignment.CenterVertically) {
                if(writable) Link("－"){put((value-step).coerceAtLeast(min))}
                Words(if(asTime) clock(value) else duration(value),20,Pine,true,Modifier.weight(1f),true)
                if(writable) Link("＋"){put((value+step).coerceAtMost(max))}
            }
        }
        Rule()
    }
    NumberLine("早奶参考时间",plan.morning,450,570,15,true){plan=plan.copy(morning=it)}
    NumberLine("白天两顿奶之间约",plan.interval,180,270,15){plan=plan.copy(interval=it)}
    NumberLine("照护甲提前多久做辅食",plan.prep,20,90,5){plan=plan.copy(prep=it)}
    NumberLine("照护乙留多久回家",plan.road,10,45,5){plan=plan.copy(road=it)}
    NumberLine("早奶和下午奶，提前多久提醒",plan.lead,5,30,5){plan=plan.copy(lead=it)}
    NumberLine("睡前奶参考时间",plan.bedtimeMilk,1170,1290,15,true){plan=plan.copy(bedtimeMilk=it)}
    Gap()
    if(writable) {
        Big("保存时间",Modifier.fillMaxWidth()){
            val value=timeSetting(old,plan,ui.who)
            ui.scope.launch {
                if(withContext(Dispatchers.IO){app.ledger.save(space,value,old)}) {
                    app.afterWrite();ui.show("时间已调整")
                } else ui.show("家人也改了，请重新核对")
                ui.close()
            }
        }
        Link("恢复示例时间"){plan=Plan()}
    } else Soft("知道了",Modifier.fillMaxWidth()){ui.close()}
}

@Composable fun Conflicts(ui: Ui) {
    SheetTitle(ui,"跟家人核对")
    Tip(if(ui.app.linked) "不同版本目前只有这台手机能看到。请先当面或打电话核对，再决定保留哪份。" else "同一件事有两份记录。先确认原来和导入的内容，再选保留哪份。",true)
    if(ui.info.clashes.isEmpty()) {Gap();Words("需要核对的记录都处理好了。",17,Pine,true)}
    for(row in ui.info.clashes) key(row.entry.id) {
        if(row.canChooseParts()) ReviewSharedPlan(ui,row) else ReviewRecord(ui,row)
    }
}

@Composable private fun ReviewRecord(ui:Ui,row:Row) {
    val remote=requireNotNull(row.conflict)
    val who=ui.who
    val ns=ui.info.space
    val writable=who.canEdit(row.entry.kind.code)
    var pick by remember(row) {mutableStateOf<Boolean?>(null)}
    Gap(15)
    Words(if(row.entry.kind==Kind.PLAN) "作息和辅食清单" else row.entry.day.toString()+"  "+row.entry.kind.title,18,Ink,true)
    if(row.foodDispute()) {
        Gap(8)
        Tip("先看两边有没有记不舒服。暂停可疑食材，当面告诉家人，必要时先就医。确认保留前先记下需要留下的内容。",true)
    }
    for((mine,e) in listOf(true to row.entry,false to remote)) {
        Gap(8)
        val text=if(e.deleted) "已撤回" else if(e.kind==Kind.PLAN) {
            val p=Plan.decode(e.detail)
            "早奶 ${clock(p.morning)} · 间隔 ${p.interval} 分钟 · 备餐 ${p.prep} 分钟 · 回家 ${p.road} 分钟 · 睡前 ${clock(p.bedtimeMilk)} · 提前 ${p.lead} 分钟\n"+(Pantry.decode(e.note)?.summary() ?: "食材清单版本不同，请先核对")
        } else listOf(e.day.toString(),clock(e.minute),if(e.kind==Kind.VISIT) e.note else "",e.summary).joinToString(" ")
        val side=if(!ui.app.linked) {if(mine) "导入的" else "原来的"} else if(mine) "本机" else "家庭里的"
        val label=side+" · "+e.by.label+"\n"+text
        if(writable)Choice("保留"+label,pick==mine,Modifier.fillMaxWidth()){pick=mine}
        else Words(label,17,Ink)
    }
    Gap(10)
    if(!writable) {
        Tip(if(row.entry.kind in listOf(Kind.VISIT,Kind.PLAN)) "请让家长或照护者核对后确认。" else "请让照护乙或照护甲核对后确认。")
        Gap();Rule()
        return
    }
    Big("已核对，确认保留",Modifier.fillMaxWidth(),enabled=pick!=null){
        val keep=pick ?: return@Big
        if(ui.app.space!=ns || ui.app.role!=who)return@Big
        ui.scope.launch {
            val ok=withContext(Dispatchers.IO){ui.app.ledger.resolve(ns,row,keep,who=who)}
            if(ok) ui.app.afterWrite() else ui.show("家人又更新了，请重新核对")
        }
    }
    Gap();Rule()
}
