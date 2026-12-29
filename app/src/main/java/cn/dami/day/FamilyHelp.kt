package cn.dami.day

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import java.time.Instant

fun returnText(day:Timeline,minute:Int?=null):String {
    val back=day.step(Kind.BACK)
    val meal=day.step(Kind.MEAL)
    return when {
        day.record(Kind.BACK)?.done==true -> "今天已经记过回家了"
        back==null || meal==null || !day.relevant(Kind.BACK) || day.record(Kind.BACK)!=null -> "核对提醒和家人的最新记录"
        minute!=null && minute>meal.end -> "午餐时间已过，出门前核对下一项"
        else -> clock(back.start)+" 往回走  ·  "+clock(meal.start)+" 左右吃辅食"
    }
}

fun lastContact(app:DamiApp):String {
    if(app.lastSync==0L) return "还没完整同步过"
    val last=Instant.ofEpochMilli(app.lastSync).atZone(china)
    return "上次完整同步  ${last.monthValue} 月 ${last.dayOfMonth} 日  "+clock(last.minOfDay())
}

@Composable fun HandBanner(ui:Ui) {
    Block(bg=Peach,pad=14,action={ui.open(Sheet.Hands)}) {
        Words("两人都记了接手，请当面确认  ›",18,Brick,true)
        Words("确认谁在照看小芽，再离开。",16,Ink)
    }
}
@Composable fun Hands(ui:Ui) {
    SheetTitle(ui,"谁在照看小芽？")
    val stats=ui.info.today.stats
    if(stats.ambiguousHands.isNotEmpty()) {
        Tip("同一分钟两人都点了接手。先当面确认，记错的人再点自己的记录，改时间或撤回。",true)
        for(entry in stats.ambiguousHands) {
            Gap()
            Block(bg=Paper,pad=13) {
                Words(clock(entry.minute)+"  "+entry.by.label+"登记",19,Ink,true)
                Words(entry.meetAt?.let{"约 "+clock(it)+" 碰头"} ?: "只记接手",17,Muted)
                if(entry.by==ui.who) Link("改正我的记录"){ui.edit(Kind.HAND,entry.day,entry)}
            }
        }
        Gap();Words("核对前保留已约好的碰头提醒。请两台手机都同步一次。",16,Muted)
    } else {
        Words(stats.handoff?.handLine ?: "今天暂时没记接手",18,Pine,true)
        Gap();Tip("碰头时先确认小芽有人照看。确认接过小芽的人再点下面的按钮。")
        if(ui.who.carer) {
            Gap();Big("我来记接手",Modifier.fillMaxWidth()){ ui.edit(Kind.HAND) }
        }
    }
    Gap();Soft("回到今天",Modifier.fillMaxWidth()){ ui.tab=0;ui.close() }
}

@Composable fun SwitchPrompt(ui:Ui,prompt:Sheet.Switch) {
    SheetTitle(ui,"还有记录没对好")
    Tip(prompt.reason,true)
    Gap()
    Big("返回原身份处理",Modifier.fillMaxWidth()){ ui.close();ui.tab=3 }
    Gap();Soft("加密导出记录",Modifier.fillMaxWidth()){ui.open(Sheet.Transfer)}
    Link("保留旧记录，切换到"+prompt.role.label+"本机模式"){ui.profile(prompt.role,true)}
}

@Composable fun Receipt(ui:Ui,sheet:Sheet.Receipt) {
    SheetTitle(ui,if(sheet.pairing) "已加入家庭" else "换机记录导入结果")
    Words(sheet.report.text,18,Ink,true)
    Gap()
    Tip("同一条记录内容相同只留一份。两人分别记的临时事项会各自保留，请检查有无重复。原件请等核对好再清理。")
    if(sheet.report.check>0 || ui.info.clashes.isNotEmpty()) {
        Gap();Big("核对两份记录",Modifier.fillMaxWidth()){ui.open(Sheet.Conflicts)}
    }
    Gap();Soft(if(sheet.pairing && ui.who.carer) "去检查提醒" else "去看记录",Modifier.fillMaxWidth()){
        if(sheet.pairing && ui.who.carer) ui.open(Sheet.Setup) else {ui.tab=1;ui.close()}
    }
}

@Composable fun Away(ui:Ui) {
    val info=ui.info
    val app=ui.app
    val running by app.outingUntil.collectAsStateWithLifecycle(context=Dispatchers.Main.immediate)
    val busy by app.busy.collectAsStateWithLifecycle(context=Dispatchers.Main.immediate)
    val err by app.issue.collectAsStateWithLifecycle(context=Dispatchers.Main.immediate)
    val ready=app.alerts && app.reminders.canShow()
    val restricted=app.alerts && app.powerSetup.check().system.restricted==true
    SheetTitle(ui,"出门前看一下")
    if(restricted) {
        Tip("后台被限制，锁屏可能收不到。请先和家人约好回家时间。",true)
        Link("去检查后台运行"){ui.open(Sheet.PowerSetup)}
    }
    if(info.today.stats.ambiguousHands.isNotEmpty()) {HandBanner(ui);Gap()}
    if(info.near.isNotEmpty()) {FeedBanner(ui,ui.today);Gap()}
    if(info.clashes.isNotEmpty()) {
        Block(bg=Peach,pad=0) {
            NextRow("有记录待核对","先问家人，时间可能会变",Icons.Rounded.Difference){ui.open(Sheet.Conflicts)}
        };Gap()
    }
    Block(bg=LightGold) {
        Words("按这台手机的记录",16,Earth,true);Gap(6)
        Words(returnText(info.today,ui.time.minOfDay()),20,Ink,true)
        val day=info.today
        val back=day.step(Kind.BACK)
        if(back!=null && day.relevant(Kind.BACK) && day.record(Kind.BACK)==null) {
            Gap(8)
            val cue=info.rings.firstOrNull{it.kind==Kind.BACK}
            val extra=app.extraReturn(ui.today)
            val past=ui.time.minOfDay()>=back.start && cue==null
            val status=when {
                past -> "参考返程时间已到，请直接联系家人。"
                !ready -> "这台手机未开提醒，不会提醒返程。"
                cue!=null -> (if(restricted) "计划 " else "这台手机已安排 ")+clock(Instant.ofEpochMilli(cue.at).atZone(china).minOfDay())+" 提醒返程"
                ui.who==Role.CARETWO && Kind.BACK.code in app.muted -> "照护乙的返程提醒已单独关闭。"
                ui.who==Role.CAREONE && !extra -> "默认由照护乙收返程提醒，这台手机还没安排。"
                else -> "这台手机没有待响的返程提醒。"
            }
            Words(status,17,if(ready && !restricted && cue!=null) Pine else Brick,true)
            if(ready && !past) {
                if(ui.who==Role.CARETWO && Kind.BACK.code in app.muted)
                    Link("重新打开返程提醒"){ app.toggleReminder(Kind.BACK,true) }
                if(ui.who==Role.CAREONE) Toggle("今天我也收返程提醒","只加在这台手机，明天恢复默认。",extra){
                    app.setExtraReturn(ui.today,it)
                }
            }
        }
        val saved=info.today.stats.lastBottle
        if(saved!=null) {Gap(6);Words("上次喝奶  "+saved.relativeClock(ui.today),17,Ink)}
        if(ready) {
            val cue=info.next
            Gap(7)
            if(cue!=null) {
                val at=Instant.ofEpochMilli(cue.at).atZone(china)
                Words("下条提醒  "+(if(at.toLocalDate()==ui.today) "" else "${at.monthValue} 月 ${at.dayOfMonth} 日 ")+
                    clock(at.minOfDay())+"  "+cue.kind.title,16,Earth,true)
            } else Words("目前没有排好的提醒",16,Earth)
            if(!app.reminders.precise()) Words("定时权限未开，提醒可能迟到。",16,Brick,true)
        } else Words("这台手机的提醒还没开",17,Brick,true)
        Link(if(ready) "检查或试响提醒" else "去开提醒"){ui.open(Sheet.Alerts)}
    }
    Gap()
    if(app.linked) {
        Block(bg=LightMint) {
            Words(syncLabel(ui,err),20,Pine,true)
            Words(lastContact(app),16,Muted)
            if(app.dual && err.isEmpty() && app.lastSync>0L)
                Words(if(app.lastAway) "最近通过外出连接" else "最近通过家里网络",16,Muted)
            if(err.isNotEmpty()) Words(err,16,Brick,true)
            if(info.pending>0) Words("手机上有 ${info.pending} 条还没传给家人",16,Brick,true)
            Gap()
            Big(if(busy) "正在核对…" else "现在和家人同步",Modifier.fillMaxWidth(),Icons.Rounded.Sync,enabled=!busy){ ui.syncNow() }
        }
        Gap()
        if(app.homeOnly) {
            Tip("只连家里 Wi-Fi。出门能打卡，临时改点请打电话。回家打开小芽核对同步。")
            Link("已有外出家庭码，重新连接"){ui.open(Sheet.Connect)}
        } else {
            if(app.dual) Words("外面开手机流量和 Tailscale，电脑要保持唤醒。两处都连接后，关掉 Wi-Fi 试一次同步。",17,Ink,true)
            Gap()
            if(running>0L) {
                val end=clock(Instant.ofEpochMilli(running).atZone(china).minOfDay())
                Big("结束外出同步（约 $end 自动停）",Modifier.fillMaxWidth()){ OutingService.stop(ui.activity) }
            } else {
                Big("开启 2 小时外出同步",Modifier.fillMaxWidth(),Icons.AutoMirrored.Rounded.DirectionsWalk){
                    if(!app.reminders.canShow()) ui.open(Sheet.Alerts)
                    else if(!OutingService.start(ui.activity)) ui.show("暂时开不了，请在应用里再试。")
                }
            }
            Gap(8)
            Words("开启后会显示一条常驻通知，约每半分钟尝试更新一次，会用流量和电量。省电或信号差可能延迟。重要改动请直接打电话。",16,Muted)
        }
    } else {
        Tip("现在只存在这台手机。已开启的提醒不用联网，其他手机还看不到记录。")
        Gap();Soft("连接家人",Modifier.fillMaxWidth()){ui.open(Sheet.Connect)}
    }
    Gap();Words("接过小芽时，当面说一声。",16,Pine,true)
    if(ui.who.carer) Link(if(info.today.stats.ambiguousHands.isEmpty()) "我已接手，约个碰头时间" else "先核对谁接手"){
        if(info.today.stats.ambiguousHands.isEmpty()) ui.edit(Kind.HAND) else ui.open(Sheet.Hands)
    }
}

@Composable fun FeedBanner(ui:Ui,day:java.time.LocalDate) {
    Block(bg=Peach,pad=14,action={ui.open(Sheet.Feeds(day))}) {
        Words("这两条喝奶记录很近，核对一下  ›",17,Brick,true)
        Words("可能是同一顿。两条都保留，按各自日期计数。",16,Ink)
    }
}

@Composable fun FeedReview(ui:Ui,day:java.time.LocalDate) {
    SheetTitle(ui,"是不是同一顿奶？")
    val pairs=if(day==ui.today) ui.info.near else ui.info.historyNear
    if(pairs.isEmpty()) { Words("已经核对好了。",18,Pine,true);return }
    Tip("时间和奶量相近。先和家人确认，应用不会自动删除。",true)
    for(pair in pairs) key(pair.key) {
        Gap()
        Block(bg=Paper,pad=13) {
            for(entry in listOf(pair.first,pair.second)) {
                Words(entry.relativeClock(day)+"  "+entry.by.label+" · "+entry.kind.title,18,Ink,true)
                Words(entry.summary.ifBlank{"未记奶量"},16,Muted)
                if(ui.who.carer) Link("查看或撤回这一条"){
                    ui.picked=entry.day
                    ui.edit(entry.kind,entry.day,entry)
                }
            }
        }
        Gap()
        Words(if(ui.who.carer) "如果是同一顿，商量好后撤回多记的那条。建议保留清单里的实际时间。"
              else "如果是同一顿，请让照护者核对后撤回多记的那条。",16,Muted)
        Gap(8)
        Big("已确认是两顿，本机不再提示",Modifier.fillMaxWidth()) {
            ui.app.confirmSeparate(pair)
            if(pairs.size==1)ui.close()
        }
    }
}
