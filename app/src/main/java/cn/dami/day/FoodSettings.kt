package cn.dami.day

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlinx.coroutines.*
import androidx.compose.ui.semantics.*

val Snapshot.pantry get() = Pantry.decode(planRow?.note)
val Snapshot.mealClashes get()=clashes.filter { it.foodDispute() }
val Snapshot.noMenu get() = incomplete || clashes.any { it.entry.kind==Kind.PLAN || it.foodDispute() }

@Composable fun KitchenStatus(ui:Ui) {
    val app=ui.app
    val issue by app.issue.collectAsState()
    val info=ui.info
    when {
        info.clashes.any { it.entry.kind==Kind.PLAN } -> {
            Tip("家人改了同一份食材或作息，先商量好再用菜单。",true)
            Link("去核对两份记录"){ui.open(Sheet.Conflicts)}
        }
        info.mealClashes.isNotEmpty() -> {
            Tip("辅食记录有分歧，可能有一边记了不适反应。先看两份记录，核对前暂停推荐。",true)
            Link("核对辅食记录"){ui.open(Sheet.Conflicts)}
        }
        info.incomplete -> Tip("正在补齐家庭记录，先和家人核对，暂时不排餐。",true)
        info.pantry==null -> Tip("这份食材清单来自其他版本，请先让家人一起更新。",true)
        !app.linked -> Words("清单仅在这台手机。连接家庭后请核对食材。",15,Muted)
        app.stale || issue.isNotEmpty() || app.lastSync==0L || info.pending>0 -> {
            Tip("这台手机的清单可能和家人不同。先当面确认吃什么、哪些暂停。"+lastContact(app),true)
            Link("立即同步"){ui.syncNow()}
        }
        else -> Words("家庭清单 · "+lastContact(app),15,Muted)
    }
}

@Composable private fun FoodSummary(pantry:Pantry) {
    Block(bg=LightMint,pad=14) {
        Words("家人确认吃惯",17,Pine,true)
        Gap(4); Words(pantry.familiar.foodNames(),17)
    }
    Gap(8)
    Block(bg=if(pantry.pause.isEmpty())Paper else Peach,pad=14){
        Words("暂不吃",17,Brick,true)
        Gap(4); Words(pantry.pause.foodNames(),17)
        if(pantry.pause.isNotEmpty()) {
            Gap(4)
            Words("有过反应的先问医生。取消暂停后仍须重新确认。",16,Brick)
        }
    }
    val related=pantry.familiar-pantry.allowed.toSet()
    if(related.isNotEmpty()) {
        Gap(8)
        Tip("可能含有暂停的配料，轮换里也先去掉"+related.foodNames()+"。",true)
    }
}

@Composable fun FoodSettings(ui:Ui) {
    val app=ui.app
    val old=remember { ui.info.planRow }
    val space=remember { app.space }
    val who=remember { ui.who }
    val first=remember { Pantry.decode(old?.note) }
    var edited by remember { mutableStateOf(first ?: Pantry()) }
    var group by remember { mutableStateOf(FoodGroup.STAPLE) }
    var review by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    SheetTitle(ui,if(review)"请再看一遍" else "家里常吃的食材")
    // A server acknowledgement, author update or clock-only adjustment is not a food change.
    // A disputed meal blocks suggestions but must not prevent pausing a suspect ingredient.
    val current=ui.info.planRow
    val changed=first!=ui.info.pantry || old!=null && current==null
    if(ui.info.incomplete || ui.info.clashes.any{it.entry.kind==Kind.PLAN} || first==null ||
        changed || app.space!=space || who!=ui.who) {
        KitchenStatus(ui)
        if(changed) {Gap();Tip("清单刚刚有变化，请关闭后再打开，避免覆盖家人的修改。",true)}
        Gap();Soft("先关闭",Modifier.fillMaxWidth()){ui.close()}
        return
    }
    if(!who.planner || review) {
        FoodSummary(edited);Gap()
        KitchenStatus(ui);Gap()
        if(!who.planner) {Tip("观察员可以看清单。想修改请和家长、照护者商量。");return}
        Words("保存只更新食材。时间、提醒和吃过的记录都不变。暂停的食材也请当面告诉家人。",16,Muted)
        if(problem.isNotEmpty()){Gap();Words(problem,17,Brick,true)}
        Gap()
        Big(if(saving)"保存中…" else "确认保存食材",Modifier.fillMaxWidth(),enabled=!saving) {
            if(saving || app.space!=space || app.role!=who)return@Big
            saving=true
            val value=kitchenSetting(current,edited,who)
            ui.scope.launch {
                val saved=runCatching { withContext(Dispatchers.IO) { app.ledger.save(space,value,current) } }
                saving=false
                when {
                    saved.isFailure -> problem="没能保存，请检查手机存储空间。"
                    saved.getOrNull()!=true -> problem="家人刚更新了清单，请关闭再打开。"
                    else -> {
                        app.afterWrite()
                        if(ui.sheet==Sheet.Foods)ui.close()
                        ui.show(if(app.linked)"食材已保存，请和家人确认同步" else "食材已保存在这台手机")
                    }
                }
            }
        }
        if(!saving) Link("回去再选"){review=false}
        return
    }
    Words("只勾家人确认吃惯、没有不适的食物。没试过就留空，有过反应选「暂不吃」。",17)
    Gap(8)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Words("吃惯 "+edited.familiar.size+" 种\n暂停 "+edited.pause.size+" 种",16,Muted,modifier=Modifier.weight(1f))
        Big("核对清单",enabled=edited!=first){review=true}
    }
    Gap()
    val tabs=listOf("主食","肉鱼蛋豆","蔬菜","水果")
    FoodGroup.entries.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            pair.forEach { g->Choice(tabs[g.ordinal],group==g,Modifier.weight(1f)){group=g} }
        }
        Gap(7)
    }
    if(group==FoodGroup.STAPLE || group==FoodGroup.MAIN) {
        Words("先核对包装配料和具体品种。吃过一种鱼，不等于吃过所有鱼。",15,Muted); Gap(6)
    }
    Food.entries.filter{it.group==group}.forEach { food ->
        val paused=food in edited.pause
        val known=food in edited.familiar
        Row(Modifier.fillMaxWidth().padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(7.dp)){
            Column(Modifier.weight(1.2f),horizontalAlignment=Alignment.CenterHorizontally) {
                Picture(food.art,42,false)
                Words(food.label,17,Ink,true,center=true)
            }
            if(!paused) Choice(if(known)"已吃惯" else "吃惯了",known,Modifier.weight(1f).semantics {
                contentDescription=food.label+if(known)"已吃惯" else "吃惯了"
                selected=known
            }) {
                edited=edited.pick(food,false)
            } else Words("已暂停",16,Brick,true,Modifier.weight(1f),center=true)
            Choice(if(paused)"取消暂停" else "暂不吃",paused,Modifier.weight(1.1f).semantics {
                contentDescription=food.label+if(paused)"取消暂停" else "暂不吃"
                selected=paused
            }) {
                edited=edited.pick(food,true)
            }
        }
        Rule()
    }
    Gap()
    if(edited!=first) {
        Big("选好了，去核对",Modifier.fillMaxWidth()){review=true}
        Gap()
    }
    FoodSummary(edited)
    Gap();KitchenStatus(ui)
    Gap(6);Words("按清单轮换，不自动试新食物。涉及过敏时还要检查配料和交叉接触，先和医生商量。",16,Muted)
}

@Composable fun InlineMeal(ui:Ui,day:LocalDate) {
    // A current-day idea is not evidence of what somebody ate on a previous day.
    if(day!=ui.today || !DamiAge(day).band.inGuide)return
    val info=ui.info
    val issue by ui.app.issue.collectAsState()
    val pantry=info.pantry
    val meal=if(pantry==null || info.noMenu)null else lunchOn(day,pantry)
    var expanded by remember(meal) { mutableStateOf(false) }
    Gap()
    Block(bg=LightGold,pad=13) {
        Words(if(meal==null)"家里常吃的食材" else "午餐参考 · 核对后再做",16,Earth,true)
        Gap(4)
        if(meal==null) {
            Words(if(info.noMenu || pantry==null)"清单待核对，先问家人。" else "从「照护本」打开「今天吃什么」，确认食材后再看搭配。",16,Earth)
        } else {
            if(pantry!=null && pantry.pause.isNotEmpty())Words("暂不吃　"+pantry.pause.foodNames(),16,Brick,true)
            IngredientRow(meal)
            if(ui.app.linked && (ui.app.stale || issue.isNotEmpty() || info.pending>0)) {
                Words("手机间可能还没同步，先问家人有没有暂停的食材。",16,Brick,true)
            }
            Link(if(expanded)"收起做法" else "看这顿怎么做"){expanded=!expanded}
            if(expanded) {
                meal.steps.forEach { Gap(6);Words(it,17) }
                Gap(6);Words(SAFER_MOUTH,16,Earth,true)
                Gap(6);Words(MEAL_BALANCE,16,Earth,true)
            }
        }
    }
}

@Composable fun FoodNoteHelper(ui:Ui,day:LocalDate,note:String,put:(String)->Unit) {
    val info=ui.info
    val choices=info.pantry?.allowed.orEmpty()
    var open by remember { mutableStateOf(false) }
    if(!info.noMenu && choices.isNotEmpty() && DamiAge(day).band.inGuide) {
        Link(if(open)"收起食材" else "点选实际吃过的食材"){open=!open}
        if(open) {
            choices.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    for(food in pair) Choice(food.label,note.contains(food.label),Modifier.weight(1f)){
                        if(note.contains(food.label))ui.show("已经写进去了，可以在下面改")
                        else appendActual(note,food)?.let(put) ?: ui.show("备注已满，请先精简")
                    }
                }
                Gap(6)
            }
        }
    }
    Words("手写也可以。记下吃了什么、大约多少、多久后有什么反应。",15,Muted)
    Gap(6)
}
