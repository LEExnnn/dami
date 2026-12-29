package cn.dami.day

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

private fun Entry.clockSummary():String {
    val p=Plan.decode(detail)
    return "早奶 ${clock(p.morning)} · 间隔 ${p.interval} 分钟\n备餐提前 ${p.prep} 分钟 · 回家提前 ${p.road} 分钟\n睡前奶 ${clock(p.bedtimeMilk)} · 奶前提醒 ${p.lead} 分钟"
}

@Composable fun ReviewSharedPlan(ui:Ui,row:Row) {
    val mine=row.entry
    val family=requireNotNull(row.conflict)
    val sameTime=mine.detail==family.detail
    val mineList=requireNotNull(Pantry.decode(mine.note))
    val otherList=requireNotNull(Pantry.decode(family.note))
    val sameFood=mineList==otherList
    val blocked=mineList.pause+otherList.pause
    var time by remember(row) {mutableStateOf<Boolean?>(if(sameTime)false else null)}
    var food by remember(row) {mutableStateOf<Boolean?>(if(sameFood)false else null)}
    var saving by remember(row) { mutableStateOf(false) }
    val who=ui.who
    if(!who.planner) {
        Gap();Tip("这份作息和食材需要核对，请让家长或照护者确认。",true)
        return
    }
    val ns=ui.info.space
    val linked=ui.app.linked
    val mineText=if(linked)"本机" else "导入的"
    val otherText=if(linked)"家里的" else "原来的"
    Gap(15)
    Words("作息和食材分开核对",20,Ink,true)
    Gap(8)
    if(blocked.isNotEmpty()) {
        Tip("两边暂停的都先不吃　"+blocked.foodNames()+"。如需恢复，核对后再到食材清单单独确认。",true)
        Gap(8)
    }
    if(!sameFood && (mine.note.isBlank() || family.note.isBlank())) {
        Tip("有一边没带食材清单，可能还在用旧版。请先让全家更新，再核对吃惯的食材。",true)
        Gap(8)
    }
    Words(if(sameTime)"作息相同" else "先选作息",18,Pine,true)
    Gap(6)
    if(sameTime)Words(family.clockSummary(),16,Ink) else {
        Choice(mineText+"作息 · "+mine.by.label+"\n"+mine.clockSummary(),time==true,Modifier.fillMaxWidth()){time=true}
        Gap(8)
        Choice(otherText+"作息 · "+family.by.label+"\n"+family.clockSummary(),time==false,Modifier.fillMaxWidth()){time=false}
    }
    Gap()
    Words(if(sameFood)"食材相同" else "再选吃惯的食材",18,Pine,true)
    Gap(6)
    if(sameFood)Words((mineList.familiar-blocked).foodNames(),16,Ink) else {
        Choice(mineText+"食材\n"+(mineList.familiar-blocked).foodNames(),food==true,Modifier.fillMaxWidth()){food=true}
        Gap(8)
        Choice(otherText+"食材\n"+(otherList.familiar-blocked).foodNames(),food==false,Modifier.fillMaxWidth()){food=false}
    }
    Gap()
    if(time!=null && food!=null) {
        val preview=row.reviewPlan(time==true,food==true,who)
        Block(bg=LightMint,pad=14) {
            Words("核对后将保留",17,Pine,true);Gap(5)
            Words(preview.clockSummary(),16,Ink)
            Gap(6)
            Words(requireNotNull(Pantry.decode(preview.note)).summary(),16,Ink)
        };Gap()
    }
    Big(if(saving)"正在保存…" else "确认作息和食材",Modifier.fillMaxWidth(),enabled=!saving && time!=null && food!=null) {
        val clock=time ?: return@Big
        val foods=food ?: return@Big
        if(saving || !who.planner || ui.app.space!=ns || ui.app.role!=who)return@Big
        saving=true
        ui.scope.launch {
            val applied=runCatching { withContext(Dispatchers.IO) { ui.app.ledger.resolve(ns,row,clock,foods,who) } }
            saving=false
            when {
                applied.getOrNull()==true -> {ui.app.afterWrite(); ui.show("已核对作息和食材")}
                applied.isFailure -> ui.show("没能保存，请检查手机存储空间")
                else -> {ui.app.notifyChange();ui.show("家人又更新了，请重新核对")}
            }
        }
    }
    Gap();Rule()
}
