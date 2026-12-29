package cn.dami.day

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

@Composable private fun BrandPicker(setup: PowerSetup, close: ()->Unit) {
    for (item in listOf(null,PhoneBrand.VIVO,PhoneBrand.IQOO,PhoneBrand.OTHER)) {
        Choice(item?.label ?: "自动识别（${setup.detected.label}）",item==setup.selected,Modifier.fillMaxWidth()) {
            setup.select(item)
            close()
        }
        Gap(8)
    }
    Words("有些 iQOO 会显示 vivo，设置方法相同。",16,Muted)
    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) { Link("返回") { close() } }
}

@Composable internal fun PowerPanel(
    ui: Ui, state: PowerCheck, scroll: ScrollState, canTest: Boolean, wantsCards: Boolean, next: ()->Unit
) {
    val setup=ui.app.powerSetup
    val brand=state.brand
    var choosing by rememberSaveable { mutableStateOf(false) }
    var focus by rememberSaveable(brand.id) { mutableStateOf<String?>(null) }
    val step=PowerStep.entries.find { it.id==focus } ?: state.pending.firstOrNull()
    LaunchedEffect(step,brand,choosing) { scroll.scrollTo(0) }
    Box(Modifier.fillMaxWidth().clipToBounds().background(LightGold)) {
        SkyArt(false)
        Row(Modifier.fillMaxWidth().padding(start=17.dp,end=10.dp,top=10.dp,bottom=9.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Words("小芽的后台设置",16,Earth,true)
                Gap(4)
                Words(when {
                    choosing -> "选择手机品牌"
                    step==null && state.checked -> "后台三项已核对"
                    step==null -> "还有项目没确认"
                    else -> "第 ${step.ordinal+1} 步 · "+when(step) {
                        PowerStep.START -> "开自启动"
                        PowerStep.BACKGROUND -> "开后台运行"
                        PowerStep.BATTERY -> "调电池设置"
                    }
                },22,Ink,true,Modifier.semantics { heading() })
            }
            Mascot(73.dp)
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal=16.dp).padding(bottom=9.dp)) {
        if (choosing) {
            Gap(14)
            BrandPicker(setup) { choosing=false; focus=null }
            return@Column
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Words((if(setup.selected==null) "识别到" else "已选")+" · "+brand.label,17,Pine,true,Modifier.weight(1f))
            Link("换品牌") { choosing=true }
        }
        StepSigns(PowerStep.entries.map { item->
            val s=state.status(item)
            Sign(item.title,item.sign,if(s==PowerStatus.CHECK) "" else s.label,s.accepted,s==PowerStatus.RESTRICTED)
        },step?.ordinal ?: -1) { focus=PowerStep.entries[it].id }
        Gap(13)
        if (step!=null) {
            key(brand.id,step.id) { PowerAction(ui,state,step,scroll) { focus=null } }
            Rule()
        } else {
            Words(when {
                state.system.restricted==true -> "后台被限制，锁屏可能收不到。"
                state.checked -> "自启动和后台运行由你确认。"
                else -> "点上面的图可以补设。锁屏时提醒可能晚到。"
            },17,if(state.system.restricted==true) Brick else Ink)
            Gap(12)
        }
        val label=when {
            !canTest -> "回到提醒设置"
            step!=null && state.pending.isNotEmpty() -> if(wantsCards) "先跳过，去试弹" else "先跳过，试通知"
            else -> "下一步，试提醒"
        }
        if (step==null) Big(label,Modifier.fillMaxWidth(),Icons.Rounded.NotificationsActive,action=next)
        else Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) { Link(label,Muted,next) }
        if(brand.vivoFamily) MoreInfo("清后台后收不到？") {
            Words("在最近任务里下拉小芽卡片。看到已锁住就可以了。也可以在卡片菜单选「锁定」。",17)
            Gap(5)
            Words("如果点过「强行停止」，请重新打开小芽。",16,Earth,true)
        }
    }
}

@Composable private fun PowerAction(
    ui: Ui, state: PowerCheck, step: PowerStep, scroll: ScrollState, advance: ()->Unit
) {
    val setup=ui.app.powerSetup
    val status=state.status(step)
    val brand=state.brand
    val turn=ui.activity.foregroundTurn
    val targets=remember(brand,step,turn) { PowerSettings.available(ui.activity,brand,step) }
    var tried by rememberSaveable { mutableStateOf<String?>(null) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var manual by rememberSaveable { mutableStateOf(false) }
    var away by rememberSaveable { mutableStateOf(false) }
    val paths=PowerSettings.after(targets,tried)
    val selected=paths.firstOrNull()
    val openedTarget=targets.find { it.route==opened }
    val page=openedTarget?.page ?: selected?.page
    val lastRoute=opened ?: selected?.route
    val hasAnother=lastRoute!=null && PowerSettings.after(targets,lastRoute).isNotEmpty()
    val byHand=manual || selected==null || failed
    val returned=away && (opened!=null || manual)
    val confirm=state.system.canConfirm(step) && returned && status!=PowerStatus.CONFIRMED
    fun reset() { opened=null; failed=false; manual=false; away=false }
    // Launch success alone is never a confirmation. A failed intent or a
    // click on "manual" still needs a real trip away from this Activity.
    DisposableEffect(ui.activity,opened,manual) {
        val observer=LifecycleEventObserver { _,event ->
            if (event==Lifecycle.Event.ON_STOP && (opened!=null || manual)) away=true
        }
        ui.activity.lifecycle.addObserver(observer)
        onDispose { ui.activity.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(tried,turn) { scroll.scrollTo(0) }

    if(status==PowerStatus.RESTRICTED) {
        Words("后台被限制，锁屏可能收不到。",17,Brick,true)
        Gap(7)
    }
    if (byHand) {
        if(failed) Words("手机没能跳转，请从设置里找。",17,Brick,true)
        Words(step.byHand(brand),18)
    } else if (!confirm && !status.accepted) {
        Wayfinding(step.route(brand,page))
    }
    if (confirm) {
        Words("「小芽日记」的开关开了吗？",19,Ink,true)
        Words("手机无法核实，看到已打开再确认。",16,Muted)
        Gap(12)
        Big("我已打开",Modifier.fillMaxWidth(),Icons.Rounded.Check) {
            if(setup.confirm(step)) advance() else ui.show("手机设置有变化，请再看一下")
        }
        Gap(8)
    } else {
        Gap(6)
        Words(when {
            status==PowerStatus.EXEMPT -> "系统已允许小芽不受电池优化限制。"
            status==PowerStatus.CONFIRMED -> "上次由你确认，手机无法自动核实。"
            status==PowerStatus.OPTIMIZED && returned -> "还在优化，请只给小芽解除限制。"
            step==PowerStep.BATTERY -> "只改小芽，可能稍费电。"
            else -> "设好后，按返回键回来确认。"
        },16,if(status==PowerStatus.OPTIMIZED && returned) Earth else Muted)
        Gap(11)
    }
    val variants=if(manual) targets.filter { it.page==PowerPage.SETTINGS } else paths
    if(variants.isNotEmpty() && !failed) {
        val label=when {
            manual -> "打开手机设置"
            returned || status.accepted -> "再去看一下"
            tried!=null && variants.first().page==PowerPage.SETTINGS -> "打开手机设置"
            tried!=null -> if (variants.first().page==PowerPage.APP_INFO) "去应用信息" else "试另一个入口"
            else -> step.goLabel(brand,variants.first().page)
        }
        val open: ()->Unit = {
            opened=null; failed=false; away=false
            val result=PowerSettings.launch(ui.activity,variants)
            opened=result?.route
            failed=result==null
        }
        if(confirm || status.accepted) Soft(label,Modifier.fillMaxWidth(),Icons.Rounded.Settings,open)
        else Big(label,Modifier.fillMaxWidth(),Icons.Rounded.Settings,action=open)
    } else if(!manual) {
        Soft("我自己去设置",Modifier.fillMaxWidth()) { manual=true; away=false }
    }
    Gap(2)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
        Box(Modifier.weight(1f),contentAlignment=Alignment.Center) {
            Link(when {
                byHand -> "返回原方法"
                !hasAnother && tried!=null -> "查看手动路径"
                else -> "找不到？换方法"
            }) {
                reset()
                if(byHand) tried=null
                else if(hasAnother) tried=lastRoute
                else manual=true
            }
        }
        Box(Modifier.weight(1f),contentAlignment=Alignment.Center) {
            when {
                status==PowerStatus.CONFIRMED || status==PowerStatus.SKIPPED ->
                    Link("重新核对",Muted) { setup.reset(step); reset();tried=null }
                status==PowerStatus.EXEMPT -> Link("继续") { advance() }
                else -> Link("跳过这一项",Muted) { setup.skip(step); advance() }
            }
        }
    }
    if(!byHand) MoreInfo("手动怎么找") { Words(step.byHand(brand),17) }
}
