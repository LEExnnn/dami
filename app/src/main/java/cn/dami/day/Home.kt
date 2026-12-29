package cn.dami.day

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable fun Welcome(ui: Ui) {
    Column(Modifier.widthIn(max=540.dp).fillMaxSize().verticalScroll(rememberScrollState())
        .padding(22.dp,16.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        Gap(12)
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(LightGold)) {
            SkyArt(false)
            Column(Modifier.fillMaxWidth().padding(horizontal=15.dp,vertical=22.dp),
                horizontalAlignment=Alignment.CenterHorizontally) {
                Mascot(144.dp)
                Gap(6); Words("小芽日记",32,Ink,true)
                Words("一家人，一起陪我长大",17,Earth)
            }
        }
        Gap(24)
        Words("今天谁来陪小芽？",23,Ink,true,Modifier.fillMaxWidth())
        Gap(14)
        Roles(ui)
        Gap(20); Rule(); Gap(17)
        Soft("我有家庭码，连接家人",Modifier.fillMaxWidth(),Icons.Rounded.Link) { ui.open(Sheet.Connect) }
        Gap(12)
    }
}
@Composable fun Roles(ui: Ui) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
        for(r in listOf(Role.CAREONE,Role.CARETWO)) {
            Column(Modifier.weight(1f).clip(Rounded).background(if(r==Role.CAREONE) Pine else Color(0xFF2D655F))
                .clickable { ui.profile(r) }.padding(16.dp,17.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Words(r.label,24,White,true,Modifier.weight(1f))
                    Pic(Icons.AutoMirrored.Rounded.ArrowForward,White)
                }
                Gap(5)
                Words(if(r==Role.CAREONE) "主带和照护" else "准备和陪玩",16,White)
            }
        }
    }
    Gap(12)
    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
        for(r in listOf(Role.VIEWER,Role.OWNERONE,Role.OWNERTWO)) {
            Big(r.label,Modifier.weight(1f),color=White,fg=Pine){ui.profile(r)}
        }
    }
}

@Composable fun BoxScope.SkyArt(night: Boolean) {
    Canvas(Modifier.matchParentSize()) {
        val w=size.width; val h=size.height
        val col=if(night) Color(0xFFDDD6FB) else Color(0xFFFFD579)
        drawCircle(col.copy(alpha=.52f),w*.37f, Offset(w*.94f,h*.08f))
        drawCircle(Color.White.copy(alpha=.22f),w*.19f,Offset(w*.83f,h*.01f))
        fun star(x: Float,y: Float,r: Float){
            val p=Path()
            p.moveTo(x,y-r)
            p.quadraticTo(x,y,x+r,y)
            p.quadraticTo(x,y,x,y+r)
            p.quadraticTo(x,y,x-r,y)
            p.quadraticTo(x,y,x,y-r)
            drawPath(p,if(night) Grape.copy(alpha=.55f) else Color(0xFFE99E26))
        }
        star(w*.59f, h*.13f,9.dp.toPx())
        star(w*.91f,h*.30f,6.dp.toPx())
        star(w*.54f,h*.28f,4.dp.toPx())
    }
}

@Composable fun Home(ui: Ui, version: Int) {
    val info=ui.info
    val timeline=info.today
    val role=ui.who
    val t=ui.time.minOfDay()
    val issue by ui.app.issue.collectAsState(context=kotlinx.coroutines.Dispatchers.Main.immediate)
    val list=rememberLazyListState()
    val scope=rememberCoroutineScope()
    val focus=timeline.focus(role,t)
    var remaining by remember { mutableStateOf(false) }
    val steps=timeline.steps.filter { !remaining || timeline.record(it.kind)==null }
    val appointments=info.visits.filter { it.state==PLANNED && it.day==ui.today && it.day.at(it.minute)>ui.time.toInstant().toEpochMilli() }
    val checkHands=timeline.stats.ambiguousHands.isNotEmpty()
    val needsCheck=info.needsReview
    val check=remember(role,version) { if(role.carer) ui.app.phoneSetup.check() else null }
    val restricted=remember(role,version) { ui.app.alerts && ui.app.powerSetup.check().system.restricted==true }
    LazyColumn(Modifier.fillMaxSize(),state=list,contentPadding=PaddingValues(horizontal=18.dp,vertical=10.dp)) {
        item("top") {
            Gap(5)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Words("小芽日记",28,Ink,true)
                    Words(ui.today.label(),16,Muted)
                }
                Column(Modifier.clip(RoundedCornerShape(18.dp)).background(White)
                    .clickable { ui.tab=3 }.padding(12.dp,9.dp),horizontalAlignment=Alignment.CenterHorizontally){
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Words(role.label,17,Pine,true);Pic(Icons.Rounded.ExpandMore,Pine,18)
                    }
                    Words(syncLabel(ui,issue),14,if(issue!="" || needsCheck) Brick else Muted)
                }
            }
            Gap(12)
            if(role.carer) Hero(ui,focus) else ViewerHero(ui,issue)
            Gap(9)
            if(checkHands) { HandBanner(ui);Gap(10) }
            if(info.near.isNotEmpty()) { FeedBanner(ui,ui.today);Gap(10) }
            if(info.clashes.isNotEmpty()) {
                Block(bg=Peach,pad=14,action={ui.open(Sheet.Conflicts)}) {
                    Words("有 ${info.clashes.size} 条记录要和家人核对  ›",17,Brick,true)
                    Words("同一件事记了两次，先问清楚再决定。",15,Brick)
                }
                Gap(10)
            }
            if(ui.app.linked && (issue!="" || info.pending>0 || info.incomplete || ui.app.stale) && !needsCheck) {
                Block(bg=LightGold,pad=14,action={ui.open(Sheet.Away)}) {
                    Words(when {
                        issue!="" -> "暂时没连上，先问问家人  ›"
                        info.pending>0 -> "还有 ${info.pending} 条记录待上传  ›"
                        info.incomplete -> "记录还没补齐，先问问家人  ›"
                        else -> "有一阵没同步了，点这里核对  ›"
                    },16,Earth,true)
                    if(issue!="" && info.pending>0) Words("${info.pending} 条还在手机上",16,Muted)
                }
                Gap(10)
            }
            if(restricted) {
                Block(bg=Peach,pad=13,action={ui.open(Sheet.PowerSetup)}) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Picture(Art.CELL,42,false);GapW(9)
                        Words("后台被限制，锁屏可能收不到。点这里检查",17,Brick,true,Modifier.weight(1f))
                        Pic(Icons.Rounded.ChevronRight,Brick)
                    }
                }
                Gap(10)
            }
            if(check!=null && !check.complete) {
                val silent=!check.enabled || check.notices!=NoticeAccess.ON
                val heading=if(silent) "提醒没开，点这里设置" else
                    "还差 ${check.missing.size} 步 · 继续设置提醒"
                Block(bg=if(silent) Peach else LightGold,pad=14,action={ui.open(Sheet.Setup)}) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        val color=if(silent) Brick else Earth
                        Pic(if(silent) Icons.Rounded.NotificationsOff else Icons.Rounded.NotificationsActive,color);GapW(8)
                        Words(heading,17,color,true,Modifier.weight(1f));Pic(Icons.Rounded.ChevronRight,color)
                    }
                }
                Gap(10)
            }
            if(role.carer) Shortcuts(ui,timeline) else {
                Summary(timeline)
                Gap(9)
                Soft("看看这七天",Modifier.fillMaxWidth(),Icons.Rounded.DateRange){ui.open(Sheet.Week)}
            }
            val hand=timeline.stats.handoff
            if(hand!=null) {
                Gap(10)
                Block(bg=LightMint,pad=13,action={if(role.carer)ui.edit(Kind.HAND) else ui.showToday()}){
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Pic(Kind.HAND.icon,Pine,22);GapW(8)
                        Words(hand.handLine,16,Pine,true,Modifier.weight(1f))
                        Pic(Icons.Rounded.ChevronRight,Pine,19)
                    }
                }
            }
            if(appointments.isNotEmpty()) {
                Gap()
                Block(pad=0) {
                    appointments.forEach { a -> NextRow(clock(a.minute)+"  "+a.title,"今天的预约",Icons.Rounded.Event){ui.edit(a.kind,a.day,a)} }
                }
            }
            if(role.carer) {
                Gap(10)
                val due=timeline.step(Kind.BACK)
                val lunch=timeline.step(Kind.MEAL)
                val active=due!=null && lunch!=null && timeline.relevant(Kind.BACK) &&
                    timeline.record(Kind.BACK)==null && ui.time.minOfDay()<=lunch.end
                Block(bg=Sky,pad=12,action={ui.open(Sheet.Away)}) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Picture(if(active) Art.HOME else Art.PRAM,44,false)
                        GapW(9)
                        Column(Modifier.weight(1f)) {
                            Words("出门前看一下",17,Lake,true)
                            if(active) Words(clock(due!!.start)+" 往回走  ·  "+clock(lunch!!.start)+" 吃辅食",16,Ink,true)
                        }
                        Pic(Icons.Rounded.ChevronRight,Lake)
                    }
                }
            }
            Gap(8)
            MealShortcut(ui)
            Gap(5)
            Section("一天的清单",if(remaining) "看全部" else "只看未记") { remaining=!remaining }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                val count=timeline.steps.count { timeline.record(it.kind)?.done==true }
                Words("已记 $count 项 · 时间可调整",15,Muted,modifier=Modifier.weight(1f))
                val pos=steps.indexOfFirst { it.kind==focus?.kind }
                if(pos>=1) Link("跳到当前 ↓"){ scope.launch { list.scrollToItem(pos+1) } }
            }
        }
        itemsIndexed(steps,key={ _,s->s.kind.code }) { i,s ->
            val e=timeline.record(s.kind)
            val band=period(s.start)
            if(i==0 || period(steps[i-1].start)!=band){
                Gap(12); Words(band,17,Pine,true,Modifier.padding(start=3.dp));Gap(8)
            }
            TaskRow(ui,s,e,s.kind==focus?.kind)
            Gap(8)
        }
        item {
            if(steps.isEmpty()) Tip("今天的清单都看过啦，辛苦了！")
            Gap(12);Words("夜里按需照顾，夜奶可以随时记。",15,Muted,modifier=Modifier.fillMaxWidth(),center=true);Gap(18)
        }
    }
}
private fun period(m: Int)=when(m) { in 0..659 -> "早上"; in 660..839->"中午"; in 840..1079->"下午"; else ->"晚上" }
fun syncLabel(ui: Ui,issue: String) = when {
    ui.info.needsReview -> "待核对"
    !ui.app.linked -> "仅本机"
    issue!="" -> "暂未连上"
    ui.info.pending>0 -> "待上传"
    ui.info.incomplete -> "正在补齐"
    ui.app.lastSync==0L -> "连接中"
    ui.app.stale -> "待刷新"
    else -> "已同步"
}
@Composable fun Hero(ui: Ui,focus: Step?) {
    val night=focus==null
    val role=ui.who
    val late=ui.time.minOfDay() !in 360..1350
    val early=focus!=null && ui.time.minOfDay()<focus.prepare
    val accent=if(night) Grape else Earth
    val large=LocalDensity.current.fontScale>1.2f
    val heroTitle=focus?.kind?.title ?: if (late) "夜里按需照顾" else "辛苦啦"
    val voice=focus?.job(role) ?: if(late) "我醒了再看看，夜里不响铃。" else "有新情况，可以随手记下来。"
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(
        Brush.linearGradient(if(night) listOf(Lilac,Color(0xFFF3F1FF)) else listOf(Color(0xFFFFE4A2),Color(0xFFFFF0CD))))) {
        SkyArt(night)
        Column(Modifier.fillMaxWidth().padding(if(large) 13.dp else 18.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Words(if(night) "小芽说  ·  "+role.label else if(early) "接下来" else "现在可以",16,accent,true)
                    Gap(4)
                    Words(heroTitle,if(large) 24 else 27,Ink,true)
                    if(focus!=null){ Gap(4); Words(focus.time,19,accent,true) }
                }
                Mascot(if(large) 77.dp else 109.dp)
            }
            Gap(9)
            val caution=if(ui.info.needsReview) "先跟家人核对，再按这个时间安排。" else ""
            if(caution.isNotEmpty()) { Words(caution,16,Brick,true);Gap(6) }
            val readout=caution+role.label+"，"+(focus?.voice ?: heroTitle)+"。"+voice+"。"
            if(large) {
                Words(voice,18,Ink,true)
                Listen(ui,readout)
            } else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Words(voice,18,Ink,true,Modifier.weight(1f))
                GapW(6)
                Listen(ui,readout)
            }
            Gap(9)
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                if(focus!=null) {
                    Big(if(focus.kind.milk) "记喝奶" else if(focus.kind.supplement) "去核对" else "去打卡",
                        Modifier.weight(1.3f),Icons.Rounded.CheckCircle) {ui.edit(focus.kind)}
                    Big(if(early) "看记录" else if(large) "10分后" else "10 分钟后",
                        Modifier.weight(1f),color=White.copy(alpha=.85f),fg=Pine) {
                        if(early) ui.showToday() else ui.later(focus.kind)
                    }
                } else {
                    Big(if(late) "记夜奶" else "随手记",Modifier.weight(1f),if(late) Kind.NIGHT.icon else Kind.NOTE.icon,
                        color=Grape){ ui.edit(if(late) Kind.NIGHT else Kind.NOTE) }
                    Big("看记录",Modifier.weight(1f),color=White,fg=Grape){ui.showToday()}
                }
            }
        }
    }
}

private fun Ui.showToday() { picked=null; tab=1 }

@Composable fun ViewerHero(ui: Ui,issue:String) {
    val today=ui.info.today
    val latest=today.stats.completed.lastOrNull() ?: ui.info.week.filter { it.done && it.day==ui.today.minusDays(1) }.maxWithOrNull(chronological)
    val connect=!ui.app.linked && latest==null
    val uncertain=ui.info.needsReview || (ui.app.linked &&
        (issue.isNotEmpty() || ui.info.pending>0 || ui.info.incomplete || ui.app.stale))
    Block(bg=LightGold,pad=16) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Words(ui.who.label+"，来看小芽啦",21,Ink,true)
                Gap(7)
                Words(when {
                    connect -> "连接家人后，就能看到今天的记录。"
                    latest==null -> "今天还没有新记录"
                    else -> latest.relativeClock(ui.today)+"  "+latest.title
                },19,Earth,true)
                if(latest!=null) {
                    Words(latest.by.label+"记下的",16,Muted)
                    if(latest.summary.isNotBlank()) { Gap(5);Words(latest.summary,17,Ink,lines=3) }
                }
            }
            Mascot(if(LocalDensity.current.fontScale>1.2f) 75.dp else 95.dp)
        }
        Gap(9)
        if(connect) Big("用家庭码连接",Modifier.fillMaxWidth(),Icons.Rounded.Link){ui.open(Sheet.Connect)}
        else {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Big("看记录",Modifier.weight(1f),Icons.Rounded.History){ui.showToday()}
                GapW(12)
                Listen(ui,today.readToday(ui.who,uncertain),"听近况")
            }
            if(!ui.app.linked) Link("用家庭码连接"){ui.open(Sheet.Connect)}
        }
    }
}

@Composable fun Shortcuts(ui: Ui,timeline: Timeline) {
    val items=timeline.quickItems(ui.time.minOfDay())
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Words("记一笔",22,Ink,true,Modifier.weight(1f))
        Row(Modifier.heightIn(min=48.dp).clip(Rounded).clickable { ui.open(Sheet.More(ui.today)) }
            .padding(horizontal=10.dp), verticalAlignment=Alignment.CenterVertically) {
            Pic(Icons.Rounded.Add,Pine,23);GapW(3);Words("更多",18,Pine,true)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale=LocalDensity.current.fontScale
        val width=(maxWidth.value-10f)/2f
        val stacked=width < 59+66*scale
        val compact=width < 83+70*scale
        Column(verticalArrangement=Arrangement.spacedBy(9.dp)) {
            items.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    pair.forEach { item ->
                        val waking=item.kind==Kind.AWAKE
                        val tile=Modifier.weight(1f).fillMaxHeight().heightIn(min=if(compact) 65.dp else 73.dp)
                            .clip(RoundedCornerShape(19.dp)).background(if(waking) LightGold else White)
                            .clickable(role=androidx.compose.ui.semantics.Role.Button,onClickLabel="记录"+item.label) {
                                ui.edit(item.kind,quick=true)
                            }.padding(horizontal=if(stacked) 5.dp else if(compact) 8.dp else 11.dp,vertical=if(compact) 7.dp else 10.dp)
                        val milk=timeline.stats.lastBottle?.takeIf { item.kind.milk && it.amount>0 }
                        if(stacked) {
                            Column(tile,verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                                KindSpot(item.kind,42);Gap(4)
                                Words(item.label,20,Ink,true,center=true)
                                if(item.recent.isNotEmpty()) Words(item.recent,16,Muted,center=true)
                                if(milk!=null) Words("${milk.amount} 毫升",16,Muted,center=true)
                            }
                        } else {
                            Row(tile,verticalAlignment=Alignment.CenterVertically) {
                                KindSpot(item.kind,if(compact) 37 else 45);GapW(if(compact) 6 else 9)
                                Column(Modifier.weight(1f)) {
                                    Words(item.label,20,Ink,true)
                                    if(item.recent.isNotEmpty()) Words(item.recent,16,Muted)
                                    if(milk!=null) Words("${milk.amount} 毫升",16,Muted)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable fun TaskRow(ui: Ui,step: Step,e: Entry?,current: Boolean) {
    val kind=step.kind
    val shape=RoundedCornerShape(19.dp)
    Row(Modifier.fillMaxWidth().clip(shape)
        .background(if(current) LightMint else White)
        .then(if(current) Modifier.border(1.5.dp,Pine,shape) else Modifier)
        .clickable {ui.edit(kind)}.padding(14.dp),
        verticalAlignment=Alignment.CenterVertically) {
        KindSpot(kind,42); GapW(12)
        Column(Modifier.weight(1f)) {
            Words(if(e==null) step.time else clock(e.minute)+"  ·  "+e.by.label+(if(e.done) "已记" else "已跳过"),
                15,if(current || e?.done==true) Pine else Muted,true)
            Gap(3); Words(kind.title,19,Ink,true)
            val line=when {
                e!=null -> e.summary
                current || kind.supplement -> step.job(ui.who)
                else -> ""
            }
            if(line!="") { Gap(3); Words(line,16,Muted) }
        }
        GapW(7)
        if(e?.done==true) Pic(Icons.Rounded.CheckCircle,Pine,28,"已记录")
        else if(e==null && ui.who.carer) Pic(Icons.Rounded.AddCircleOutline,if(current) Pine else Muted,27,"记录")
        else Pic(Icons.Rounded.ChevronRight,Muted)
    }
}
