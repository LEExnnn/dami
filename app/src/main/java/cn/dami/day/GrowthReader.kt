package cn.dami.day

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.saveable.rememberSaveable
import java.time.LocalDate

@Composable fun GrowthReader(ui:Ui,age:DamiAge) {
    var selected by remember(age.day) { mutableStateOf(age.band) }
    val current=selected==age.band
    val previewAge=if(current)age else DamiAge(selected.firstDay)
    Block(bg=LightMint,pad=16) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Words("小芽今天 "+age.label,22,Pine,true)
                Gap(5);Words(age.upcoming,16,Ink)
            }
            Mascot(65.dp)
        }
        Gap(7)
        Words("示例生日 $damiBirthday · 北京时间",15,Muted)
    }
    if(age.band==AgeBand.CLOCK) {
        Gap();Tip(age.band.rhythm,true);return
    }
    Section("按月龄看",if(current)null else "回到本月"){
        ui.activity.reader.stop();selected=age.band
    }
    AgeBand.entries.filter{it.inGuide}.chunked(2).forEach { pair->
        Row(horizontalArrangement=Arrangement.spacedBy(9.dp),modifier=Modifier.fillMaxWidth()) {
            pair.forEach { stage->
                Choice(stage.label+(if(stage==age.band)" · 当前" else ""),selected==stage,Modifier.weight(1f)){
                    ui.activity.reader.stop();selected=stage
                }
            }
        }
        Gap(8)
    }
    if(!current) {
        Gap(3)
        Tip("正在预览 "+selected.label+" 的照护方法。今天的菜单、作息和提醒都保持原样。",true)
    }
    val title=if(current)"现在怎么带" else "预览 · "+selected.label
    val cards=buildList {
        if(selected.inGuide) {
            add(CareStep("先看小芽会做什么",selected.focus))
            add(CareStep("奶和辅食",selected.rhythm))
            add(CareStep("做成什么样",selected.texture+" 由大人陪着坐直吃，先确认没有硬块、骨头和刺。"))
            add(CareStep("换尿布",selected.diaper+" 湿了或有便便及时换。"))
            add(CareStep("洗澡",selected.bath+" 洗澡全程有大人在伸手可及处扶稳。"))
            add(CareStep("睡觉",sleepRange(previewAge)+(if(previewAge.months<12)" "+BABY_BED else " 保持熟悉的睡前顺序。")))
            add(CareStep("一起玩",selected.play))
        } else add(CareStep("适用范围",selected.rhythm))
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Words(title,20,if(current)Pine else Earth,true,Modifier.weight(1f))
        Listen(ui,title+"。"+cards.joinToString("。"){it.heading+"。"+it.body})
    }
    cards.forEachIndexed { index,step ->
        if (index==0 || step.alert) GuidanceCard(step)
        else {
            val art=listOf(Art.TOY,Art.MILK,Art.BOWL,Art.NAPPY,Art.TUB,Art.MOON,Art.BUDDIES).getOrElse(index){Art.BOOK}
            val safety=when(art) {
                Art.BOWL -> "坐直吃，先查硬块、骨头和刺。"
                Art.TUB -> "全程由大人扶稳，不能离手。"
                Art.MOON -> if(previewAge.months<12) BABY_BED else "保持熟悉的睡前顺序。"
                else -> null
            }
            Block(pad=10) {
                Row(verticalAlignment=Alignment.Top) {
                    Picture(art,48);GapW(12)
                    Column(Modifier.weight(1f)){
                        key(selected,step.heading) { MoreInfo(step.heading){Words(step.body,18)} }
                        if(safety!=null) Words(safety,16,Earth,true)
                    }
                }
            }
            Gap(8)
        }
    }
    Tip(GROWTH_SCOPE)
    Gap()
    CareRows(ui,listOf(CarePage.MENU,CarePage.CLINIC,CarePage.NIGHT))
    Gap()
    SourceFooter(ui,growthSources+listOf(Source.OLDER,Source.TODDLER,Source.VISITS,Source.PLAY,Source.HOURS,Source.DIAPER,Source.BATH,Source.SLEEP,Source.CHOKE))
}

@Composable internal fun IngredientRow(idea:LunchIdea) {
    val items=idea.food
    if(LocalDensity.current.fontScale>1.25f) {
        items.forEach { item->
            Row(verticalAlignment=Alignment.CenterVertically){
                Picture(item.art,48,false);GapW(10);Words(item.label,18,Ink,true)
            }
        }
    } else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        for (item in items) Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
            Picture(item.art,54,false)
            Words(item.label,17,Ink,true,center=true)
        }
    }
}

@Composable private fun LunchCard(ui:Ui,idea:LunchIdea,demo:Boolean,alternate:Boolean=false,reveal:Boolean=false) {
    val words=idea.steps
    val fruit=idea.fruit
    val fruitText=if(fruit!=null)"水果可选 "+fruit.label+"。"+fruit.prep else ""
    val tag=when{demo->"示例 · 先确认";alternate->"备选搭配";else->"午餐参考"}
    val date=idea.date
    val dateText=(if(date==ui.today)"今天  " else "")+date.label()
    val audio=buildString {
        if(demo)append(ONLY_EXAMPLE)
        if(alternate)append("这是备选搭配。是否多吃一餐，先问家长和儿保。")
        append(dateText+"。"+tag+"。"+idea.name+"。")
        append("先问家人有没有暂停的食材，核对配料。")
        append(words.joinToString(" ")+fruitText+SAFER_MOUTH+MEAL_BALANCE)
    }
    Block(bg=if(demo)LightGold else LightMint,pad=16) {
        val top:@Composable ()->Unit = {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Tag(tag,White,if(demo)Earth else Pine)
                GapW(8)
                Words(dateText,16,Ink,true,Modifier.weight(1f))
            }
            Gap(9)
            IngredientRow(idea)
            Gap(6)
            if(alternate) Words("备选不改菜单。加餐先问家长和儿保。",16,Pine)
            else if(demo) Words(ONLY_EXAMPLE,17,Earth,true)
            else Words("先核对配料和暂停清单。按胃口吃，不要求吃完。",16,Pine)
        }
        if(reveal) RevealCareAnswer(idea,top) else top()
        Gap(2)
        Row(verticalAlignment=Alignment.CenterVertically) {
            Words(idea.band.label+" · 做法",17,Ink,true,Modifier.weight(1f)); Listen(ui,audio)
        }
        key(idea,demo,alternate) {
            var step by rememberSaveable { mutableIntStateOf(0) }
            val index=step.coerceIn(0,words.lastIndex)
            Block(bg=White,pad=13) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Tag("第 ${index+1} / ${words.size} 步",if(demo)LightGold else LightMint,if(demo)Earth else Pine)
                    GapW(8)
                    Words(idea.food.getOrNull(index)?.label ?: if(index==words.lastIndex) "收好餐具" else "开饭前",17,Ink,true,Modifier.weight(1f))
                }
                Gap(8)
                Words(words[index],18)
                Gap(12)
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    if(index>0) Soft("上一步",Modifier.weight(1f)){step=index-1}
                    Big(if(index==words.lastIndex)"从头看" else "下一步",Modifier.weight(1f)){
                        step=if(index==words.lastIndex)0 else index+1
                    }
                }
                MoreInfo("全部做法") {
                    words.forEachIndexed { i,line->
                        Row(verticalAlignment=Alignment.Top) {
                            Words((i+1).toString(),17,if(demo)Earth else Pine,true,Modifier.width(25.dp))
                            Words(line,17,Ink,modifier=Modifier.weight(1f))
                        }
                        if(i!=words.lastIndex)Gap(8)
                    }
                }
            }
        }
        Gap(9)
        Words("坐稳再喂，大人看着。现做现吃，剩下丢弃。",16,Earth,true)
        MoreInfo("这顿怎么搭配") { Words(MEAL_BALANCE,17) }
        if(fruit!=null) {
            Gap(12); Block(bg=White,pad=12) {
                Row(verticalAlignment=Alignment.CenterVertically){Picture(fruit.art,42,false);GapW(9);Words("水果可选 · "+fruit.label,17,Pine,true)}; Gap(4);Words(fruit.prep,17)
                Gap(4);Words("已吃惯再选，按胃口安排，不必加一顿。",15,Muted)
            }
        }
    }
}

@Composable private fun MenuRows(ui:Ui,pantry:Pantry,demo:Boolean) {
    val week=menuWeek(ui.today,pantry)
    var expanded by remember(ui.today,pantry) { mutableStateOf<LocalDate?>(null) }
    Block(pad=0) {
        week.forEachIndexed { i,(date,pick)->
            val idea=if(demo)menuExample(date,pantry,false) else pick
            val band=DamiAge(date).band
            if(i>0) Rule()
            val title=(if(i==0)"今天  " else "")+date.label()+(if(i>0 && band!=DamiAge(date.minusDays(1)).band)" · "+band.label else "")
            if(idea==null) {
                Column(Modifier.padding(15.dp)){
                    Words(title,17,Ink,true)
                    Gap(4);Words(if(band.inGuide)"食材不够，先和家人商量" else band.rhythm,16,Muted)
                }
            } else {
                Row(Modifier.fillMaxWidth().clickable{
                    ui.activity.reader.stop()
                    expanded=if(date==expanded)null else date
                }.padding(14.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){
                        Words(title,16,if(i==0)Pine else Muted,true)
                        Gap(5);Words(idea.name,17,Ink,true)
                    }
                    GapW(6)
                    Pic(if(date==expanded)Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,Pine,25,
                        if(date==expanded)"收起这天的做法" else "展开这天的做法")
                }
                if(date==expanded) LunchCard(ui,idea,demo,reveal=true)
            }
        }
    }
}

@Composable fun MenuReader(ui:Ui,age:DamiAge) {
    val info=ui.info
    val pantry=info.pantry
    val ready=age.band.inGuide && pantry!=null && !info.noMenu
    val idea=if(ready)lunchOn(age.day,pantry)else null
    val option=if(ready && idea!=null)alternateOn(age.day,pantry) else null
    var other by remember(age.day,pantry,ready) { mutableStateOf(false) }
    val example=if(ready)menuExample(age.day,pantry,info.noMenu) else null
    var showExample by remember(age.day,pantry,ready) { mutableStateOf(false) }
    val demo=example!=null
    val today=age.day
    val role=ui.who
    val disputed=info.mealClashes.map {it.entry.id}.toSet()
    val foodLog=info.week.filter{it.foodRecord && it.id !in disputed}.sortedWith(chronological.reversed())
    val previous=foodLog.filter{it.day!=today}
    var past by remember { mutableStateOf(false) }
    var showWeek by remember(age.day,pantry,ready) { mutableStateOf(false) }
    val noonRecord=info.today.record(Kind.MEAL)?.takeUnless { it.id in disputed }
    LaunchedEffect(age.day,pantry,ready,noonRecord) { ui.activity.reader.stop() }
    Words("小芽 "+age.label+" · 随月龄调整做法",16,Muted,true)
    Gap(10)
    if(!age.band.inGuide) Tip(age.band.rhythm,true)
    else {
        KitchenStatus(ui)
        Gap(9)
        if(noonRecord!=null) {
            val status=if(noonRecord.done)"午间辅食已由"+noonRecord.by.label+"记在 "+clock(noonRecord.minute)+"，请勿重复喂。"
                else "午间辅食今天标记为跳过，请先和家人核对。"
            Tip(status+"下方搭配只供参考。",true)
            Gap(9)
        }
        if(ready) {
            if(pantry.pause.isNotEmpty()) {
                Tip("暂不吃　"+pantry.pause.foodNames()+"。备餐前核对所有配料。",true);Gap()
            }
            when {
                idea!=null -> LunchCard(ui,idea,false)
                example!=null -> {
                    Block(bg=LightMint,pad=16) {
                        Words("先选家里吃惯的食材",21,Pine,true)
                        Gap(6)
                        Words("请先确认孩子已经适应的食物，再查看示例搭配。",17)
                        if(!role.planner) {Gap(6);Words("观察员可以看，家长或照护者可以选。",16,Pine)}
                    }
                }
                else -> Tip("今天还搭不成一餐。至少选一种吃惯的主食和一种肉、蛋或豆类，还可以选蔬菜。鱼虾只在周二、周五候选。")
            }
            if(option!=null) {
                Link(if(other)"收起备选搭配" else "想换口味，看另一种搭配") {
                    ui.activity.reader.stop()
                    other=!other
                }
                if(other) LunchCard(ui,option,false,alternate=true,reveal=true)
            }
            Gap()
            Soft(if(role.planner)"选择常吃和暂停的食材" else "查看家里常吃的食材",Modifier.fillMaxWidth(),Icons.Rounded.Restaurant){ui.open(Sheet.Foods)}
            if(example!=null) {
                Gap(6)
                Link(if(showExample)"收起示例" else "先看看一周搭配示例"){
                    ui.activity.reader.stop()
                    showExample=!showExample;showWeek=showExample
                }
                if(showExample) LunchCard(ui,example,true,reveal=true)
            }
            if(!demo || showExample) {
                Section(if(demo)"一周搭配示例" else "接下来 7 天",if(showWeek)"收起" else "展开做法"){
                    ui.activity.reader.stop()
                    showWeek=!showWeek
                }
                if(showWeek) {
                    Words(if(demo) ONLY_EXAMPLE else "每一天都可以点开。食材少会重复，不够就留空。轮换日子是家庭安排，鱼虾也要算上其他餐吃的。",16,Muted)
                    Gap(10); MenuRows(ui,pantry,demo);Gap()
                }
            }
        }
        Gap(8)
        Tip(SAFER_MOUTH+" 不加盐、糖或酱油。一岁内不给蜂蜜。",true)
    }
    Gap(8)
    Section("实际吃过的辅食")
    Block(pad=15){
        val meals=foodLog.filter{it.day==today}
        if(disputed.isNotEmpty()) {
            Tip("还有辅食记录待核对，次数暂不含这些记录。确认有没有不适反应，先和家人说清楚。",true)
            Link("查看两边的辅食记录"){ui.open(Sheet.Conflicts)}
            if(role.planner && info.clashes.none{it.entry.kind==Kind.PLAN}) Soft("去暂停可疑食材",Modifier.fillMaxWidth()){ui.open(Sheet.Foods)}
            Gap()
            Words("今天其他记录 "+meals.size+" 次",19,Pine,true)
        } else Words("今天已记 "+meals.size+" 次",19,Pine,true)
        Gap(4)
        Words("只统计家人打卡。",16,Muted)
        val dayEntries=if(past)foodLog else meals
        dayEntries.forEach { item->
            Gap(9); Rule();Gap(9)
            Words(item.relativeClock(today)+" · "+(if(item.extraFood) EXTRA_FOOD else "午间辅食")+" · "+item.by.label,16,Ink,true)
            Gap(4);Words(item.note.ifBlank{"没写食材"},17)
        }
        if(previous.isNotEmpty()) Link(if(past)"只看今天" else "看近 7 天的记录"){past=!past}
        if(role.carer && age.months>=6) {
            Gap()
            val noon=info.today.record(Kind.MEAL)
            Soft(if(noon==null)"记午间辅食" else "查看午间这条记录",Modifier.fillMaxWidth()){ui.edit(Kind.MEAL)}
            Gap(7); Soft("另记一次辅食",Modifier.fillMaxWidth()){ui.extraMeal()}
        }
    }
    Gap(12)
    if(age.band.inGuide) {
        Block(pad=12) { MoreInfo("一天安排几顿"){ Words(age.band.rhythm+" 本页提供搭配点子，不代表全天饮食。",17) } }
        Gap(8)
        GuidanceCard(CareStep("如果今天在试新食物",TASTES+" 在实际记录里写清楚，先不勾「吃惯了」。若已出现反应，停喂并及时就医。"))
    }
    CareRows(ui,listOf(CarePage.EAT,CarePage.ALLERGY,CarePage.CLINIC))
    Gap()
    SourceFooter(ui,menuSources+listOf(Source.ASSESS,Source.AVOID,Source.CHOKE,Source.CUES))
}
