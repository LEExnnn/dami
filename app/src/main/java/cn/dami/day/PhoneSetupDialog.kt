package cn.dami.day

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

private fun SetupStep.button() = when (this) {
    SetupStep.ENABLE -> "打开每天提醒"
    SetupStep.NOTICE -> "允许手机通知"
    SetupStep.CLOCK -> "去开定时权限"
    SetupStep.CARD -> "去开大弹窗"
}

private fun Ui.configure(step: SetupStep) {
    val r = app.reminders
    when (step) {
        SetupStep.ENABLE -> app.setFlag("alerts", true)
        SetupStep.NOTICE -> when (r.noticeAccess()) {
            NoticeAccess.PERMISSION -> askNotifications()
            NoticeAccess.ON -> app.notifyChange()
            NoticeAccess.CHANNEL -> go(r.settings(true))
            NoticeAccess.APP -> go(r.settings())
        }
        SetupStep.CLOCK -> if (r.precise()) app.notifyChange() else go(r.alarmSettings())
        SetupStep.CARD -> if (r.overlay.granted()) app.notifyChange() else go(r.overlay.accessPage())
    }
}

@Composable internal fun PendingTrial(r:Reminders, active:PhoneTrial) {
    Block(bg=LightMint,pad=14) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Picture(Art.CLOCK,48,false)
            GapW(9)
            Words("测试已安排",20,Pine,true,Modifier.weight(1f))
        }
        Gap(9)
        Words(when(active) {
            PhoneTrial.WAIT_REBOOT -> "请在 ${r.restartLimit()} 前重启并解锁。停在桌面等约 30 秒。"
            PhoneTrial.AFTER_REBOOT -> "已经重启，亮屏等提醒。"
            PhoneTrial.RECENTS -> "划走最近任务里的小芽，先别再打开。"
            PhoneTrial.BRIGHT -> "切到其他应用，等 10 秒看小芽。"
            PhoneTrial.LOCK -> "马上锁屏，等 10 秒再看通知。"
        },18)
        Gap(9)
        Soft("取消这次测试",Modifier.fillMaxWidth()) { r.cancelTrial() }
    }
    Gap(10)
}

@Composable internal fun PhoneSetupDialog(ui: Ui, version: Int) {
    val app=ui.app
    val setup=app.phoneSetup
    val role=ui.who
    val r=app.reminders
    val state=remember(version) { setup.check() }
    val active=remember(version,ui.time) { r.activeTrial() }
    val power=app.powerSetup
    val background=remember(version) { power.check() }
    val direct=ui.sheet==Sheet.PowerSetup
    val second=direct || (state.complete && !background.reviewed)
    val missing=state.missing
    var choice by remember { mutableStateOf<SetupStep?>(null) }
    val step=choice?.takeIf { it in missing } ?: missing.firstOrNull()
    val scroll=rememberScrollState()
    var extraTests by rememberSaveable { mutableStateOf(false) }
    val showTests=extraTests && step==null && !second && active==null
    // AppOps can lag behind onResume after the system's special access panels.
    DisposableEffect(setup) {
        setup.onGuideOpened()
        onDispose { setup.refresh() }
    }
    LaunchedEffect(ui.activity.foregroundTurn, state, background) {
        delay(710)
        if (setup.check()!=state || power.check()!=background) app.notifyChange()
    }
    LaunchedEffect(step,second,active,showTests) {
        if(step!=null || second || active!=null) extraTests=false
        scroll.scrollTo(0)
    }
    fun dismiss() {
        if(second) power.finish()
        if(direct) { ui.open(Sheet.Alerts); return }
        if (!setup.check().complete) setup.later()
        ui.close()
    }
    // Keep the platform's dimmed floating dialog on older devices. On Android
    // 15+ the app consumes its own insets so three-button navigation cannot
    // overlap either of the test actions.
    Dialog(onDismissRequest={if(showTests) extraTests=false else dismiss()},
        properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=Build.VERSION.SDK_INT<35)) {
        Column(Modifier.safeDrawingPadding().widthIn(max=482.dp).fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp)
            .clip(RoundedCornerShape(28.dp)).background(White).verticalScroll(scroll)) {
            if(second) {
                PowerPanel(ui,background,scroll,state.complete,state.wantsCards) {
                    power.finish()
                    if (setup.check().complete) ui.open(Sheet.Setup)
                    else ui.open(Sheet.Alerts)
                }
                return@Column
            }
            Box(Modifier.fillMaxWidth().clipToBounds().background(LightGold)) {
                SkyArt(false)
                Row(Modifier.fillMaxWidth().padding(start=18.dp,end=10.dp,top=14.dp,bottom=12.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Words("小芽的提醒设置",16,Earth,true)
                        Gap(4)
                        Words(if(showTests) "清后台和重启" else if(step==null) "提醒权限已开" else role.label+"，还差 "+missing.size+" 步",
                            24, Ink,true,Modifier.semantics { heading() })
                    }
                    Mascot(86.dp)
                }
            }
            Column(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,top=14.dp,bottom=6.dp)) {
                if(active!=null) PendingTrial(r,active)
                if(step!=null) {
                    val appointment=step==SetupStep.ENABLE && !role.carer
                    StepSigns(state.steps.map { item->
                        Sign(item.title,item.sign,if(state.done(item)) "已开启" else if(step==item) "这一步" else "",state.done(item))
                    },state.steps.indexOf(step),onlyMissing=true) { i->
                        if(state.steps[i] in missing) choice=state.steps[i]
                    }
                    Gap(11)
                    if(step==SetupStep.ENABLE) Words(if(appointment) "只看记录可以跳过。"
                        else "只打开这台手机的照护提醒。",18)
                    else {
                        Wayfinding(state.route(step))
                        Gap(6)
                        Words(when(step) {
                            SetupStep.CLOCK -> "关闭后可能晚到。改过权限请重开小芽。"
                            SetupStep.CARD -> "亮屏弹小芽，锁屏看通知。"
                            else -> "设好后按返回键。"
                        },16,Muted)
                    }
                    Gap(12)
                    Big(if(appointment) "打开预约提醒" else step.button(),Modifier.fillMaxWidth(),when(step) {
                        SetupStep.CLOCK -> Icons.Rounded.Alarm
                        SetupStep.CARD -> Icons.Rounded.PictureInPictureAlt
                        else -> Icons.Rounded.NotificationsActive
                    }) {
                        if (step in setup.check().missing) ui.configure(step) else app.notifyChange()
                    }
                    Gap(3)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                        if (role.carer && state.canPromptOutside && setup.automatic) Box(Modifier.weight(1f),contentAlignment=Alignment.Center) {
                            Link("解锁时提醒我") {
                                setup.remindAtUnlock()
                                ui.close()
                                ui.show("下次解锁时，请留意小芽的设置提示")
                            }
                        }
                        Box(Modifier.weight(1f),contentAlignment=Alignment.Center) {
                            Link(if(role.carer) "今天先跳过" else "先不设置",Muted) { dismiss() }
                        }
                    }
                } else if(active!=null) {
                    Big("完成，回到小芽",Modifier.fillMaxWidth()) { dismiss() }
                } else if(showTests) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Picture(Art.RUN,56)
                        GapW(10)
                        Words("从最近任务划走小芽。停在桌面等 1 分钟。",18,Ink,true,Modifier.weight(1f))
                    }
                    Gap(8)
                    Big("试清后台",Modifier.fillMaxWidth(),Icons.Rounded.SwipeUp) {
                        if (setup.check()==state && r.startTrial(PhoneTrial.RECENTS)) {
                            ui.close()
                            if(!ui.activity.moveTaskToBack(true)) ui.show("请到最近任务里划走小芽")
                        } else app.notifyChange()
                    }
                    Gap(6)
                    Words("划不走就跳过。别点「强行停止」。",16,Earth)
                    Gap(15);Rule();Gap(13)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Picture(Art.START,56)
                        GapW(10)
                        Words("点完后，10 分钟内自己重启并解锁。",18,Ink,true,Modifier.weight(1f))
                    }
                    Gap(8)
                    Soft("准备重启测试",Modifier.fillMaxWidth(),Icons.Rounded.RestartAlt) {
                        if(setup.check()!=state) app.notifyChange()
                        else if(!r.startTrial(PhoneTrial.WAIT_REBOOT))
                            ui.show("手机无法确认这次重启，请用日常提醒核对")
                    }
                    Gap(6)
                    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
                        Link("返回试弹页"){ extraTests=false }
                    }
                } else {
                    val cards=state.wantsCards
                    fun trial(locked:Boolean) {
                        if (setup.check()!=state) { app.notifyChange(); return }
                        if (!r.testDelayed(locked)) { app.notifyChange(); return }
                        ui.close()
                        if (!ui.activity.moveTaskToBack(true)) ui.show("请切到桌面，等约 10 秒")
                    }
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Picture(if(cards) Art.POP else Art.BELL,56)
                        GapW(10)
                        Words(if(cards) "亮屏等 10 秒，看小芽弹出来。" else "亮屏等 10 秒，看手机通知。",18,Ink,true,Modifier.weight(1f))
                    }
                    Gap(10)
                    Big(if(cards) "10 秒试弹" else "10 秒试通知",Modifier.fillMaxWidth(),Icons.Rounded.NotificationsActive) { trial(false) }
                    Gap(15);Rule();Gap(13)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Picture(Art.CLOCK,56)
                        GapW(10)
                        Words("点完马上锁屏。等 10 秒，再看通知栏。",18,Ink,true,Modifier.weight(1f))
                    }
                    Gap(10)
                    Soft("试锁屏通知",Modifier.fillMaxWidth(),Icons.Rounded.Lock) { trial(true) }
                    Gap(4)
                    Box(Modifier.fillMaxWidth(), contentAlignment=Alignment.Center) {
                        Link("完成，回到小芽") { dismiss() }
                    }
                    Rule()
                    Gap(8)
                    if(!background.checked) {
                        Words(if(background.system.restricted==true) "后台受限，锁屏可能收不到。" else "后台还有项目没确认。",16,Earth)
                    }
                    Link("检查自启动与后台运行") { ui.open(Sheet.PowerSetup) }
                    Soft("试清后台和重启",Modifier.fillMaxWidth(),Icons.Rounded.ChevronRight) { extraTests=true }
                    Gap(9)
                }
            }
        }
    }
}
