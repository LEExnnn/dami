package cn.dami.day

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.time.*

internal fun cleanNote(text: String,limit: Int): String = text.replace("\r\n","\n").replace('\r','\n')
    .filter { it=='\n' || it=='\t' || (it.code>=32 && it.code!=127) }.take(limit).dropLastWhile { it.isHighSurrogate() }

fun Ui.chooseDay(start: LocalDate, future: Boolean=false, chosen: (LocalDate)->Unit) {
    val picker=DatePickerDialog(activity,{ _,y,m,d-> chosen(LocalDate.of(y,m+1,d)) },start.year,start.monthValue-1,start.dayOfMonth)
    val local=ZoneId.systemDefault()
    picker.datePicker.minDate=LocalDate.of(2000,1,1).atStartOfDay(local).toInstant().toEpochMilli()
    picker.datePicker.maxDate=(if(future) LocalDate.of(2099,12,31) else today).atTime(23,59).atZone(local).toInstant().toEpochMilli()
    picker.show()
}
fun Ui.chooseTime(minute: Int, chosen: (Int)->Unit) {
    TimePickerDialog(activity,{_,h,m->chosen(h*60+m)},minute/60,minute%60,true).show()
}

@Composable fun AddMenu(ui: Ui,day: LocalDate) {
    SheetTitle(ui,"记一件事")
    Words(day.label(),16,Muted)
    Gap()
    val timeline=listOf(ui.info.today,ui.info.history).firstOrNull{it.day==day}
    if(timeline==null){ Words("正在读取这一天的记录…",17,Muted);return }
    if(day==ui.today) {
        val bottle=timeline.bottleAt(ui.time.minOfDay())
        if(bottle!=null) {
            Soft("记清单里的「"+bottle.title+"」",Modifier.fillMaxWidth(),bottle.icon){ui.edit(bottle,day)}
            Gap(5)
            Words("额外的一顿才选「临时喝奶」。",16,Muted)
            Gap(12)
        }
    }
    val shortcut=listOf(Kind.DIAPER,Kind.POO,Kind.MILK,Kind.NIGHT,Kind.ASLEEP,Kind.AWAKE,Kind.BATH,Kind.SWIM,Kind.HAND,Kind.NOTE)
    for(pair in shortcut.chunked(2)) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            for(kind in pair) {
                Row(Modifier.weight(1f).clip(RoundedCornerShape(15.dp)).background(Paper).clickable {
                    ui.edit(kind,day)
                }.padding(10.dp,13.dp),verticalAlignment=Alignment.CenterVertically){
                    KindSpot(kind,36);GapW(8);Words(kind.title,17,Ink,true,Modifier.weight(1f))
                }
            }
        }
        Gap(9)
    }
    if(ui.who.carer && DamiAge(day).months>=6) {
        Soft("另记一次辅食",Modifier.fillMaxWidth(),Kind.MEAL.icon){ui.extraMeal(day)}
        Gap(5)
        Words("午间那顿在清单里记。",16,Muted)
    }
    Gap(8); Rule(); Section("按清单补记")
    for(s in timeline.steps) {
        val e=timeline.record(s.kind)
        Row(Modifier.fillMaxWidth().clickable { ui.edit(s.kind,day,e) }.padding(vertical=14.dp),
            verticalAlignment=Alignment.CenterVertically) {
            KindSpot(s.kind,39);GapW(9)
            Words(s.kind.title,17,Ink,true,Modifier.weight(1f))
            Words(if(e==null) s.time else clock(e.minute)+" 已记",16,Muted)
            Pic(Icons.Rounded.ChevronRight,Muted)
        }
    }
}

@Composable fun Job(role: String,what: String,mine: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically) {
        Tag(role,if(mine) Pine else Paper,if(mine) White else Muted)
        GapW(11)
        Words(what,17,Ink,mine,Modifier.weight(1f))
    }
}

@Composable fun Field(value: String,change: (String)->Unit,label: String,numeric: Boolean=false,oneLine: Boolean=false,
                      placeholder: String="") {
    val focus=LocalFocusManager.current
    OutlinedTextField(value,onValueChange=change,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(15.dp),
        textStyle=MaterialTheme.typography.titleMedium.copy(color=Ink),
        singleLine=numeric || oneLine,maxLines=if(numeric || oneLine) 1 else 5,
        label={ Words(label,15,Muted) },
        placeholder=if(placeholder.isNotEmpty()) {{ Words(placeholder,15,Muted) }} else null,
        keyboardOptions=KeyboardOptions(keyboardType=if(numeric) KeyboardType.Number else KeyboardType.Text,
            imeAction=if(numeric) ImeAction.Done else ImeAction.Default),
        keyboardActions=if(numeric) KeyboardActions(onDone={focus.clearFocus()}) else KeyboardActions.Default)
}

@Composable fun EntryForm(ui: Ui,edit: Sheet.Edit) {
    val app=ui.app
    val focus=LocalFocusManager.current
    val old=edit.old
    // Opening a shortcut is never a write. Keep the suggested slot stable even if
    // a reminder fires, the clock ticks or a relative syncs while the sheet is open.
    val simple=old==null && (edit.kind.milk || edit.kind.sleep || edit.kind in listOf(Kind.AWAKE,Kind.POO,Kind.DIAPER))
    val canSeparate=old==null && edit.quick && edit.kind.scheduled && (edit.kind.milk || edit.kind.sleep)
    var separate by remember { mutableStateOf(false) }
    val kind=if(!separate) edit.kind else if(edit.kind.milk) Kind.MILK else Kind.ASLEEP
    var showNote by remember { mutableStateOf(!simple) }
    val visit=kind==Kind.VISIT
    val extra=kind==Kind.NOTE && (edit.extra || old?.extraFood==true)
    val syncIssue by app.issue.collectAsState()
    val timeline=listOf(ui.info.today,ui.info.history).firstOrNull{it.day==edit.day}
        ?: if(visit) ui.info.today else {Words("正在读取这一天的记录…",17,Muted);return}
    val step=timeline.step(kind)
    val who=ui.who
    val space=remember { app.space }
    val writable=who.canEdit(kind.code) && (kind!=Kind.HAND || old==null || old.by==who)
    val appointment=old?.state==PLANNED || old==null
    var day by remember { mutableStateOf(edit.day) }
    var minute by remember { mutableIntStateOf(old?.minute ?: if(visit) 540 else if(edit.day!=ui.today) step?.start ?: 720 else now().minOfDay()) }
    var amount by remember { mutableStateOf(old?.amount?.takeIf{it>0}?.toString()?:"") }
    var detail by remember { mutableStateOf(old?.detail ?: if(extra) EXTRA_FOOD else if(kind==Kind.HAND) "只记接手" else "") }
    var note by remember { mutableStateOf(old?.note ?: "") }
    var submitting by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val expectedId=old?.id ?: if(kind.scheduled) kind.key(edit.day) else null
    val collision=ui.info.clashes.any { it.entry.id==expectedId }

    fun submit(state: String=DONE,remove: Boolean=false) {
        if(submitting || !writable || app.space!=space) return
        val actual=state==DONE && !remove
        error=when {
            !remove && !visit && day==now().toLocalDate() && minute>now().minOfDay() -> "还没到这个时间，请选实际发生的时间。"
            !remove && visit && note.isBlank() -> "请写预约内容。"
            !remove && visit && state==PLANNED && !validVisitTime(true,day.at(minute),System.currentTimeMillis()) -> "请选择还没到的预约时间。"
            !remove && visit && state==DONE && !validVisitTime(false,day.at(minute),System.currentTimeMillis()) -> "还没到预约时间，可以先改时间。"
            actual && kind==Kind.HAND && (handoffDurations[detail] ?: 0)>0 && (minute+(handoffDurations[detail] ?: 0)) !in 390..1320 ->
                "碰头提醒限早上 6 点半到晚上 10 点，可以选「只记接手」。"
            actual && extra && note.isBlank() -> "请把这次实际吃的食物写下来。"
            actual && kind==Kind.NOTE && note.isBlank() -> "写点想告诉家人的事吧。"
            actual && kind.supplement && detail !in listOf(USED,UNUSED) -> "请先和家人核对，再选择实际情况。"
            actual && kind.milk && amount.isNotEmpty() && (amount.toIntOrNull() ?: 0)<=0 -> "请填实际喝下的毫升数，也可以留空。"
            else -> ""
        }
        if(error!="") return
        val value=if(remove && old!=null) old.copy(deleted=true,by=who)
        else Entry(day,kind,minute,who,old?.id ?: kind.key(day),state,
            if(actual && detail!=NURSED) amount.toIntOrNull() ?: 0 else 0,note.trim(),if(actual) detail else "")
        submitting=true
        ui.scope.launch {
            val result=runCatching { withContext(Dispatchers.IO) { app.ledger.save(space,value,old) } }
            submitting=false
            if(result.isFailure) { ui.show("没能保存，请检查手机存储空间"); return@launch }
            if(result.getOrNull()!=true) {
                ui.show("家人刚更新了这条记录，请看最新内容")
            } else {
                ui.show(when { remove->"已撤回";state==SKIP->"今天跳过";visit && state==PLANNED->"预约已记好";else->"已记下  "+clock(minute)+"  "+kind.title })
                app.afterWrite()
            }
            if(ui.sheet==edit) {
                if(visit) ui.open(Sheet.Visits) else ui.close()
            }
        }
    }

    SheetTitle(ui,if(visit) if(old==null) "添加预约" else "预约详情" else if(extra) EXTRA_FOOD else kind.title)
    if(canSeparate) {
        val extraLabel=if(edit.kind.milk) "临时喝奶" else "另一次小睡"
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            KindSpot(kind,42);GapW(9)
            Words(if(separate) "单独记一笔" else "记到清单里",17,Pine,true,Modifier.weight(1f))
            Link(if(separate) "改回"+edit.kind.title else "改记"+extraLabel){focus.clearFocus();separate=!separate}
        }
        Gap(6)
    }
    if(step!=null) {
        if(!simple) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                KindSpot(kind,58);GapW(12)
                Column(Modifier.weight(1f)) {
                    Words((if(step.optional) "看情况  " else "参考  ")+step.time,16,Earth,true)
                    if(who.carer) Words(step.job(who),18,Ink,true)
                }
            }
            if(!who.carer || kind.supplement) {
                if(who!=Role.CAREONE) Job("照护甲",step.careone,false)
                if(who!=Role.CARETWO) Job("照护乙",step.caretwo,false)
            }
            Gap(8)
        }
        if(kind.supplement) {
            Tip(step.tip,true)
            Gap(9)
            for(k in listOf(Kind.CHECK_A,Kind.CHECK_B)) {
                val record=timeline.record(k)
                Words((if(k==Kind.CHECK_A) "项目甲" else "项目乙")+"   "+(if(record?.done==true)
                    record.detail+" · "+record.by.label+" "+clock(record.minute) else "没有确认记录"),16,Ink,true)
            }
        } else {
            when {
                kind.milk -> Words("看饥饱，扭头就停。只记实际喝下的量。",16,Muted)
                kind.sleep -> Words("仰卧放在平坦坚实的独立婴儿床，床上不放松软物品。",16,Muted)
                kind==Kind.WAKE || kind==Kind.BEDPREP -> Words("这项会一起记一次换尿布。",16,Muted)
                kind in listOf(Kind.AFTERWALK,Kind.PLAY,Kind.STORE,Kind.MEAL,Kind.BACK) -> Words(step.tip,16,Muted)
            }
            if(!simple) MoreInfo("查看照护提示") {
                if (who==Role.CAREONE) Job("照护乙",step.caretwo,false)
                if (who==Role.CARETWO) Job("照护甲",step.careone,false)
                if(kind !in listOf(Kind.AFTERWALK,Kind.PLAY,Kind.STORE,Kind.MEAL,Kind.BACK)) Words(step.tip,17)
                Listen(ui,step.job(Role.OWNERONE)+"。"+step.tip)
            }
        }
        if(kind==Kind.COOK || kind==Kind.MEAL) InlineMeal(ui,day)
        if(!simple) { Gap(12);Rule() }
        Gap(10)
    } else if(extra) {
        Tip("只记额外一顿，午间那顿请用「中午吃辅食」。不会新增提醒。")
        val other=timeline.stats.completed.filter{it.foodRecord && it.id!=old?.id}
        if(other.isNotEmpty()){
            Gap(6)
            Words("这天还记过  "+other.joinToString("、"){clock(it.minute)},16,Earth,true)
        }
        Gap()
    } else if (kind==Kind.HAND) {
        Tip("当面接过小芽的人来记。到点碰头，换人要当面确认。")
        Gap()
        if(writable) {
            Words(who.label+"接手后，多久再碰头？",18,Ink,true);Gap(10)
            for(group in handoffDurations.keys.chunked(2)) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    group.forEach { value -> Choice(value,detail==value,Modifier.weight(1f)){detail=value} }
                }
                Gap(8)
            }
            val gap=handoffDurations[detail] ?: 0
            if(gap>0) {
                Words("约 "+clock(minute+gap)+" 碰头。对方需要已同步并开启提醒。",16,Muted)
                Gap()
            }
        }
    } else if (kind==Kind.BATH || kind==Kind.SWIM) {
        Tip("一位大人始终扶好小芽，另一位备好毛巾和衣物。离开水边后再来打卡。",true);Gap()
    } else if(kind==Kind.NIGHT) {
        Tip("夜里按需照顾，不定闹钟。按实际喝奶的日期和时间记录。");Gap()
    } else if(visit) {
        Tip("请按预约单填写。开了提醒的手机会在当天提前约一小时收到通知。");Gap()
    }
    if(old!=null) {
        Words(old.by.label+"记于 "+old.day.label()+" "+clock(old.minute),16,Pine,true)
        if(old.summary.isNotBlank()) {Gap(4);Words(if(extra)old.note else old.summary,16,Muted)}
        if(old.kind==Kind.VISIT && !writable) Words(old.note,18,Ink,true)
        Gap()
    }
    if(!writable) {
        if(old==null) Words("暂时没有记录",17,Muted)
        Gap();Big("知道了",Modifier.fillMaxWidth()){ui.close()};return
    }
    if(collision) {
        Tip("另一台手机也记了这一项，请先对一下。",true);Gap()
        Big("核对两份记录",Modifier.fillMaxWidth()){ui.open(Sheet.Conflicts)};return
    }
    if(!visit && (ui.info.needsReview ||
            (app.linked && (ui.info.incomplete || app.stale || syncIssue.isNotEmpty() || ui.info.pending>0)))) {
        Tip("记录可能还没对齐。先问清家人，免得重复照护。",true);Gap()
    }
    if(visit) {
        Field(note,{note=cleanNote(it,100)},"预约内容",oneLine=true,placeholder="例如，八月龄儿保")
        Gap()
    }
    if(kind.milk) {
        val recent=timeline.stats.recentBottle(minute,old?.id)
        if(recent!=null) {
            Tip(recent.by.label+" "+recent.relativeClock(day)+" 已记「"+recent.kind.title+"」"+(if(recent.amount>0) " ${recent.amount} 毫升" else "")+"。请确认是另一顿。",true)
            Gap()
        }
    }
    Row(verticalAlignment=Alignment.CenterVertically) {
        if(visit) {
            Choice(day.toString(),false,Modifier.weight(1f)){ui.chooseDay(day,true){day=it}}
        } else {
            Words(if(day==ui.today) "实际时间" else "${day.monthValue} 月 ${day.dayOfMonth} 日补记",17,Ink,true,Modifier.weight(1f))
        }
        GapW(8)
        Choice(clock(minute)+"  修改",false){ui.chooseTime(minute){minute=it}}
    }
    if(kind.supplement) {
        Gap()
        Choice(USED,detail==USED,Modifier.fillMaxWidth()){detail=USED}
        Gap(9)
        Choice(UNUSED,detail==UNUSED,Modifier.fillMaxWidth()){detail=UNUSED}
        Gap(7)
        Words("不确定就先关掉，请家人一起核对。",15,Brick,true)
    }
    if(kind==Kind.POO) {
        Gap(10)
        val changed=detail==POO_CHANGED
        Row(Modifier.fillMaxWidth().heightIn(min=64.dp).clip(RoundedCornerShape(16.dp))
            .background(if(changed) LightMint else Paper)
            .toggleable(changed,role=androidx.compose.ui.semantics.Role.Checkbox) {detail=if(it) POO_CHANGED else ""}
            .padding(horizontal=13.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
            KindSpot(Kind.DIAPER,40);GapW(9)
            Words("同时换了尿布",18,if(changed) Pine else Ink,true,Modifier.weight(1f))
            Checkbox(checked=changed,onCheckedChange=null)
        }
    }
    if(kind.milk) {
        Gap(12)
        if(detail!=NURSED) Field(amount,{v -> amount=v.filter { it in '0'..'9' }.take(3) },"实喝毫升数（可不填）",numeric=true)
        Gap(9)
        milkTypes.chunked(2).forEach { group->
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                group.forEach { type->Choice(type,detail==type,Modifier.weight(1f)){
                    focus.clearFocus()
                    detail=if(detail==type) "" else type
                    if(detail==NURSED) amount=""
                } }
            };Gap(7)
        }
    }
    if(simple && !showNote) {
        Link("＋ 写备注"){showNote=true}
    }
    if(!visit && showNote) {
        Gap(10)
        val label=when {
            extra -> "这次实际吃了什么，有什么反应"
            kind==Kind.NOTE -> "想告诉家人的事"
            kind==Kind.MEAL -> "吃了什么，有什么反应（可不填）"
            else -> "备注（可不填）"
        }
        if(kind==Kind.MEAL || extra) {
            var field by remember { mutableStateOf(TextFieldValue(note,TextRange(note.length))) }
            fun updateMeal(next:TextFieldValue) {
                note=cleanNote(next.text,400)
                field=if(note==next.text)next else next.copy(text=note)
                if(note.isNotBlank() && error=="请把这次实际吃的食物写下来。")error=""
            }
            FoodNoteHelper(ui,day,note){updateMeal(TextFieldValue(it,TextRange(it.length)))}
            OutlinedTextField(field,onValueChange={updateMeal(it)},modifier=Modifier.fillMaxWidth(),
                shape=RoundedCornerShape(15.dp),textStyle=MaterialTheme.typography.titleMedium.copy(color=Ink),
                maxLines=5,label={ Words(label,15,Muted) })
        } else Field(note,{note=cleanNote(it,400)},label)
    }
    Gap(if(simple && !showNote) 5 else 16)
    if(error!="") { Words(error,16,Brick,true);Gap(10) }
    Big(when {visit && appointment -> "保存预约";old!=null && old.done->"保存修改";kind.supplement->"保存核对结果";
        kind==Kind.HAND->"我已当面接手";kind.sleep->"已经睡着了";kind==Kind.AWAKE -> "记下睡醒时间";kind.milk->"记下这一顿";else->"完成打卡" },
        Modifier.fillMaxWidth(),Icons.Rounded.Check,enabled=!submitting) {submit(if(visit && appointment) PLANNED else DONE)}
    if(simple && step!=null) {
        MoreInfo("查看照护提示") {
            Words("参考  "+step.time,16,Earth,true)
            Job("照护甲",step.careone,who==Role.CAREONE)
            Job("照护乙",step.caretwo,who==Role.CARETWO)
            Words(step.tip,17)
            Listen(ui,step.job(Role.OWNERONE)+"。"+step.tip)
        }
    } else if(kind==Kind.POO || kind==Kind.DIAPER) {
        MoreInfo("换尿布小提示") {
            Words("先备好用品，注意翻身。脏了就换，洗净后轻轻拍干，看看皮肤。")
        }
    }
    if(visit && old!=null && appointment) {Gap(10); Soft("已去过，记为完成",Modifier.fillMaxWidth()){submit()} }
    if(old!=null) {
        if(!confirming) Link("撤回这条记录",Brick){confirming=true}
        else {
            Gap(); Tip("撤回后，家人的记录也会跟着更新。",true)
            Row { Link("保留"){confirming=false};GapW(16);Link("确认撤回",Brick){submit(remove=true)} }
        }
    } else if(kind.scheduled && !kind.supplement) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            Link("今天跳过",Muted){submit(SKIP)}
            if(day==ui.today && kind==Kind.BACK && who==Role.CAREONE && !app.extraReturn(day))
                Link("查看返程提醒"){ ui.open(Sheet.Away) }
            else if(day==ui.today) Link("10 分钟后提醒"){ui.close();ui.later(kind)}
        }
    }
}
