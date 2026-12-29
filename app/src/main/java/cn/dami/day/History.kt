package cn.dami.day

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable fun Summary(timeline: Timeline) {
    val stats=timeline.stats
    Block(pad=16) {
        val data=listOf("喝奶" to stats.bottles.size,"换尿布" to stats.diapers,
            "便便" to stats.stools,"小睡" to stats.naps)
        val icons=listOf(Art.MILK,Art.NAPPY,Art.POO,Art.MOON)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val narrow=maxWidth.value / LocalDensity.current.fontScale < 250
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                data.indices.chunked(if(narrow) 2 else 4).forEach { group->
                    Row(Modifier.fillMaxWidth()){
                        for(i in group) {
                            val (label,count)=data[i]
                            Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Picture(icons[i],31,false)
                                    GapW(3)
                                    Words(count.toString(),23,Ink,true)
                                }
                                Words(label,17,Muted,center=true)
                            }
                        }
                    }
                }
            }
        }
        val amounts=stats.bottles.count{it.amount>0}
        if(stats.completed.isNotEmpty() || stats.asleepSince!=null || stats.overnightMinutes!=null) { Gap(9);Rule();Gap(9) }
        if(amounts>0) Words("已记 $amounts 顿奶量，共 ${stats.ml} 毫升",17,Pine,true)
        else if(stats.bottles.isNotEmpty()) Words("还没填写奶量",16,Muted)
        if(stats.sleepMinutes>0) Words("已记录睡眠  ${stats.sleepMinutes} 分钟",15,Muted)
        stats.overnightMinutes?.let {Words("从前一天睡到今天共 $it 分钟，这里只算当天。",15,Muted)}
        stats.nextWake?.let { Words("这段睡眠延续到第二天 "+clock(it.minute)+"，合计只算到午夜。",15,Muted) }
        if(stats.asleepSince!=null) Words(stats.asleepSince!!.relativeClock(timeline.day)+" 记了入睡，未记睡醒",16,Muted)
        if(stats.completed.isNotEmpty()) {
            Gap(6)
            @Composable fun CheckLine(kind:Kind,modifier:Modifier) {
                val e=timeline.record(kind)
                val status=e?.detail?.takeIf{it.isNotBlank()} ?: "未核对"
                Words((if(kind==Kind.CHECK_A) "甲  " else "乙  ")+status,16,if(e?.done==true) Pine else Muted,true,
                    modifier.background(if(e?.done==true) LightMint else Paper,RoundedCornerShape(8.dp)).padding(8.dp))
            }
            if(LocalDensity.current.fontScale>1.2f) {
                CheckLine(Kind.CHECK_A,Modifier.fillMaxWidth());Gap(6);CheckLine(Kind.CHECK_B,Modifier.fillMaxWidth())
            } else Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                CheckLine(Kind.CHECK_A,Modifier.weight(1f));CheckLine(Kind.CHECK_B,Modifier.weight(1f))
            }
        }
    }
}

@Composable fun History(ui: Ui) {
    val selected=ui.picked ?: ui.today
    val history=ui.info.history
    val entries=history.entries.filter { !it.deleted && it.state!=PLANNED }.sortedWith(chronological.reversed())
    val state=rememberLazyListState()
    LaunchedEffect(selected) { state.scrollToItem(0) }
    LazyColumn(Modifier.fillMaxSize(),state,contentPadding=PaddingValues(horizontal=18.dp,vertical=12.dp)) {
        item {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Words(if(LocalDensity.current.fontScale>1.2f) "记录" else "小芽的记录",28,Ink,true,Modifier.weight(1f))
                Link("近七天"){ui.open(Sheet.Week)}
            }
            Gap(8)
            val yesterday=ui.today.minusDays(1)
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Choice(if(selected==ui.today) "看今天" else "回今天",selected==ui.today,Modifier.weight(1f).fillMaxHeight()){ui.picked=null}
                Choice("看昨天",selected==yesterday,Modifier.weight(1f).fillMaxHeight()){ui.picked=yesterday}
                Choice("选日期",selected!=ui.today && selected!=yesterday,Modifier.weight(1f).fillMaxHeight()){ui.chooseDay(selected) {ui.picked=it}}
            }
            Gap(10)
            Words(selected.label(),18,Ink,true)
            Gap(9)
            if(ui.info.mealClashes.any{it.entry.day==selected}) {
                Tip("这一天的辅食记录有分歧。下面只列本机的内容，先核对食材和反应。",true)
                Link("去核对辅食记录"){ui.open(Sheet.Conflicts)}
            }
            if(history.day==selected && ui.info.historyNear.isNotEmpty()) { FeedBanner(ui,selected);Gap(10) }
            if(history.day==selected) Summary(history)
            Gap(10)
            Row(Modifier.fillMaxWidth().heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically) {
                Words("当天记录",21,Ink,true,Modifier.weight(1f))
                if(ui.who.carer && selected==history.day)
                    Choice("＋ 补记",false,Modifier.background(White,RoundedCornerShape(14.dp))){ui.open(Sheet.More(selected))}
            }
            Gap(8)
            if(entries.isEmpty() && history.day==selected && ui.info.mealClashes.none{it.entry.day==selected}) Block {
                Words("这一天还没记过",19,Ink,true)
                Gap(6)
                Words(if(!ui.app.linked && !ui.who.carer) "去「家人」里连接家庭码，看看照护者的记录。"
                    else if(ui.who.carer) "想起来时，可以点「补记」选实际时间。" else "有了记录，就能看到小芽这天怎么过。",16,Muted)
            }
        }
        if(selected==history.day) items(entries,key={it.id}) { entry->
            Block(action={ui.edit(entry.kind,entry.day,entry)},pad=15) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    KindSpot(entry.kind,42);GapW(12)
                    Column(Modifier.weight(1f)) {
                        Words(clock(entry.minute)+"   "+entry.by.label,17,Pine,true)
                        Words(if(entry.extraFood) EXTRA_FOOD else entry.title,19,Ink,true)
                    }
                    if(entry.state==SKIP) Tag("已跳过",Paper,Muted)
                    else if(ui.who.canEdit(entry.kind.code) && (entry.kind!=Kind.HAND || entry.by==ui.who)) Words("修改",16,Pine,true)
                    Pic(Icons.Rounded.ChevronRight,Muted)
                }
                if(entry.summary.isNotEmpty() && entry.summary!="今天跳过") {
                    Gap(7); Words(if(entry.extraFood)entry.note else entry.summary,18,Ink)
                }
            }
            Gap(9)
        }
        item {Gap(14);Words("只统计已记下的情况，缺记录时请先问家人。",15,Muted);Gap(22)}
    }
}

@Composable fun WeekSummary(ui: Ui) {
    SheetTitle(ui,"小芽这七天")
    Words("点一天看详情。只统计记下来的事，没写的奶量不计入。",16,Muted)
    Gap(6)
    val disputes=ui.info.mealClashes
    if(disputes.isNotEmpty()) {
        Tip("有辅食记录需要核对，以下统计不含有分歧的那几顿。",true)
        Link("去核对辅食记录"){ui.open(Sheet.Conflicts)}
    }
    for(offset in 0..6) {
        val date=ui.today.minusDays(offset.toLong())
        val omitted=disputes.filter{it.entry.day==date}.map{it.entry.id}.toSet()
        val stats=DayStats(ui.info.week.filter{it.day==date && it.id !in omitted})
        val detail=stats.completed.lastOrNull{it.note.isNotBlank() && it.kind!=Kind.VISIT}
        Gap(10)
        Block(bg=if(offset==0) LightMint else Paper,pad=15,action={
            ui.picked=if(offset==0) null else date
            ui.tab=1
            ui.close()
        }) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Words((if(offset==0) "今天  " else "")+date.label(),17,Pine,true,Modifier.weight(1f))
                Pic(Icons.Rounded.ChevronRight,Pine,22)
            }
            Gap(5)
            if(omitted.isNotEmpty())Words("有辅食待核对",16,Brick,true)
            if(stats.completed.isEmpty()) { if(omitted.isEmpty())Words("这天还没记过",16,Muted) }
            else {
                val amt=stats.bottles.count{it.amount>0}
                val milk=if(amt>0) "，其中 "+amt+" 顿共 "+stats.ml+" 毫升" else ""
                Words("喝奶 "+stats.bottles.size+" 次"+milk,17,Ink,true)
                val meal=stats.completed.count{it.foodRecord}
                Words("辅食 "+meal+" 次  ·  小睡 "+stats.naps+" 次",16,Ink)
                Words("换尿布 "+stats.diapers+" 次  ·  便便 "+stats.stools+" 次",16,Ink)
                if(detail!=null) {
                    Gap(7)
                    Words(detail.by.label+"记的  "+detail.note,16,Muted,lines=2)
                }
            }
        }
    }
    Gap(15)
    Big("知道了",Modifier.fillMaxWidth()){ui.close()}
}

enum class Topic(val title: String,val intro: String,val iconKind: Kind,val steps: List<String>) {
    START("开始新的一天","早间照护",Kind.WAKE,listOf(
        "看看宝宝的精神状态，按需清洁，再记录实际起床时间。","与家人确认今天的计划。")),
    MILK("喂养","配合与记录",Kind.FIRST,listOf(
        "先核对最近一次喂养。","留意饥饱信号，不催促。","清洗用过的奶具。")),
    FOOD("进餐","食材和进食",Kind.MEAL,listOf(
        "确认食材和质地是否适合。","宝宝坐稳，始终有人在旁照看。")),
    CARE("清洁","日常用品",Kind.BATH,listOf(
        "提前备好用品。","换尿布注意防跌落，洗澡时始终伸手可及并扶稳。")),
    SLEEP("休息","睡眠环境",Kind.NAP,listOf(
        "有困意时可以安静陪伴。","婴儿仰卧入睡，使用坚实平坦的独立睡面。")),
    HANDOFF("换班","当面交接",Kind.WALK,listOf(
        "说清下一步要做的事。","另一位照护者明确接手后再离开。")),
    CHECK("核对照护项目","避免重复",Kind.CHECK_A,listOf(
        "确认当天的实际执行情况。","涉及用药或补充剂时务必以医嘱为准。"))
}
@Composable fun Notebook(ui: Ui) {
    val info=ui.info
    val next=info.visits.firstOrNull{it.state==PLANNED && it.day.at(it.minute)>ui.time.toInstant().toEpochMilli()}
    val baths=info.week.count{it.done && it.kind==Kind.BATH}
    val swims=info.week.count{it.done && it.kind==Kind.SWIM}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=18.dp)) {
        BookStart(ui)
        if(next!=null) {
            Gap(8)
            Block(pad=0,bg=LightGold) {
                NextRow("下次预约",shortDate(next.day)+"  "+clock(next.minute)+"  "+next.note,Icons.Rounded.Event){ui.open(Sheet.Visits)}
            }
        }
        Gap(6)
        BookTopics(ui)
        Gap(16)
        Block(bg=Sky) {
            Words("近 7 天 · 洗澡和游泳",18,Lake,true)
            Gap(6)
            Words("洗澡 $baths 次，游泳 $swims 次",21,Ink,true)
            Gap(5);Words("仅统计已记录的项目。",16,Muted)
            Link("看看怎么配合洗澡"){ui.read(CarePage.BATH)}
            if(ui.who.carer) {
                Gap()
                Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Big("记洗澡",Modifier.weight(1f),color=White,fg=Lake){ui.edit(Kind.BATH)}
                    Big("记游泳",Modifier.weight(1f),color=White,fg=Lake){ui.edit(Kind.SWIM)}
                }
            }
        }
        Gap(24)
    }
}
@Composable fun HandoverIndex(ui:Ui) {
    Words("以下是通用示例，请根据孩子的状态调整。",16,Muted); Gap()
    PictureGrid(Topic.entries.map { item->
        PictureAction(item.iconKind.art,item.title) {ui.open(Sheet.Guide(item))}
    })
}
@Composable fun GuideContent(ui: Ui,item: Topic) {
    SheetTitle(ui,item.title)
    Listen(ui,item.title+"。"+item.steps.joinToString("。"))
    Gap(8)
    item.steps.forEachIndexed { ix,s->
        Row(Modifier.fillMaxWidth()) {
            Tag((ix+1).toString());GapW(10)
            Words(s,18,Ink,modifier=Modifier.weight(1f))
        }
        Gap(15)
    }
    Tip("示例仅供参考，喂养及用药请咨询专业人员。")
    if(item==Topic.HANDOFF && ui.who.carer) {
        Gap(); Soft("记下我接手了",Modifier.fillMaxWidth(),Kind.HAND.icon){ui.edit(Kind.HAND)}
    }
    Gap(16);Big("知道了",Modifier.fillMaxWidth()){ui.close()}
}
@Composable fun Visits(ui: Ui) {
    SheetTitle(ui,"儿保和疫苗")
    Tip("请先核对接种本和预约单，儿保和疫苗分开记。",true)
    Gap()
    if(ui.who.planner) Big("添加预约",Modifier.fillMaxWidth(),Icons.Rounded.Add){ui.edit(Kind.VISIT)}
    val instant=ui.time.toInstant().toEpochMilli()
    fun expired(e:Entry)=e.state==PLANNED && e.day.at(e.minute)<=instant
    val visits=ui.info.visits.sortedWith(compareBy<Entry>{if(it.done) 2 else if(expired(it)) 1 else 0}
        .thenBy{it.day.at(it.minute)})
    if(visits.any(::expired)) {Gap();Tip("有预约时间已到。去过的点「已去过」，改期的选新时间。",true)}
    if(visits.isEmpty()) { Gap();Words("还没有登记预约。",17,Muted) }
    visits.forEach { e->
        Gap(12)
        Block(bg=Paper,action={ui.edit(Kind.VISIT,e.day,e)}) {
            Words(e.title,18,Ink,true)
            Words(e.day.toString()+"  "+clock(e.minute)+" · "+(if(e.done) "已完成" else if(expired(e)) "时间已到 · 待核对" else "已预约"),16,Muted)
        }
    }
}
