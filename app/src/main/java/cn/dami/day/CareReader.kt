package cn.dami.day

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration

private fun Ui.external(intent:Intent,message:String) {
    try { activity.reader.stop();activity.startActivity(intent) }
    catch(_:Exception){show(message)}
}

@Composable fun MealShortcut(ui:Ui) {
    Block(bg=LightGold,pad=10,action={ui.read(CarePage.MENU)}) {
        Row(Modifier.fillMaxWidth().heightIn(min=36.dp),verticalAlignment=Alignment.CenterVertically) {
            Picture(Art.BOWL,36,false)
            GapW(10)
            Words(CarePage.MENU.title,17,Earth,true,Modifier.weight(1f))
            Pic(Icons.Rounded.ChevronRight,Earth)
        }
    }
}

@Composable fun BookStart(ui:Ui) {
    val age=DamiAge(ui.today)
    Gap(14)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Words("小芽的照护本",26,Ink,true,Modifier.weight(1f))
        Link("紧急求助",Brick){ui.read(CarePage.HELP)}
    }
    Gap(8)
    Block(bg=LightMint,pad=14,action={ui.read(CarePage.AGE)}) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Mascot(74.dp);GapW(12)
            Column(Modifier.weight(1f)) {
                Words(age.label,23,Ink,true)
                Words("长大一点怎么带",17,Pine,true)
            }
            Pic(Icons.Rounded.ChevronRight,Pine)
        }
    }
    Gap()
    val info=ui.info
    val syncIssue by ui.app.issue.collectAsState()
    val verify=ui.app.linked && (ui.app.stale || info.pending>0 || syncIssue.isNotEmpty() || ui.app.lastSync==0L)
    if(verify || info.noMenu) {
        Tip("食材清单可能没同步，做饭前先问家人。",true)
        Gap(9)
    }
    PictureGrid(listOf(
        PictureAction(Art.BOWL,CarePage.MENU.title) { ui.read(CarePage.MENU) },
        PictureAction(Art.BOOK,CarePage.HANDOVER.title) { ui.read(CarePage.HANDOVER) },
        PictureAction(Art.CALENDAR,"儿保和疫苗") {ui.open(Sheet.Visits)},
        PictureAction(Art.BUDDIES,"问育儿老师") {ui.open(Sheet.Ask)}
    ))
}

private val CarePage.picture:Art get()=when(this) {
    CarePage.HELP,CarePage.ALLERGY -> Art.HEART
    CarePage.HANDOVER,CarePage.SOURCES -> Art.BOOK
    CarePage.STORAGE -> Art.WASH
    CarePage.TEETH -> Art.TOOTH
    else -> kind.art
}

@Composable fun CareRows(ui:Ui,pages:List<CarePage>) {
    PictureGrid(pages.map { page -> PictureAction(page.picture,page.title) { ui.read(page) } },100)
}

@Composable fun BookTopics(ui:Ui) {
    val day=ui.info.today
    val step=day.focus(if(ui.who.carer)ui.who else Role.CAREONE,ui.time.minOfDay())
    val link=readingFor(step?.kind,DamiAge(ui.today))
    Section("现在用得上")
    Block(bg=White,pad=0) {
        NextRow(step?.let{it.kind.title+" · "+it.time} ?: "夜里按需照顾",link.first.title,link.first.kind.icon) {
            ui.read(link.first)
        }
    }
    Section("喝奶和吃饭")
    CareRows(ui,listOf(CarePage.EAT,CarePage.ALLERGY,CarePage.MILK,CarePage.STORAGE))
    Section("每天怎样照顾")
    CareRows(ui,listOf(CarePage.DIAPER,CarePage.BATH,CarePage.NIGHT,CarePage.PLAY,CarePage.TEETH))
    Section("儿保与安全")
    CareRows(ui,listOf(CarePage.HELP,CarePage.CLINIC,CarePage.SOURCES))
    Gap(8)
}

private fun Ui.openEmergencyDialer() =
    external(Intent(Intent.ACTION_DIAL,"tel:120".toUri()),"请马上用电话手动拨打 120")

@Composable private fun Dial120(ui:Ui) {
    val message="中国大陆急救。还需按拨出键，其他地区拨当地急救电话。"
    val call:@Composable (Modifier)->Unit = { modifier->
        Big("打开拨号盘 · 120",modifier,Icons.Rounded.Call,Brick) { ui.openEmergencyDialer() }
    }
    if(LocalConfiguration.current.screenWidthDp>540 && LocalConfiguration.current.screenHeightDp<480){
        Row(verticalAlignment=Alignment.CenterVertically) {
            call(Modifier.weight(1f));GapW(14)
            Words(message,15,Brick,modifier=Modifier.weight(1f))
        }
    } else {
        call(Modifier.fillMaxWidth())
        Gap(5)
        Words(message,15,Brick)
    }
}

@Composable fun CareReader(ui:Ui,page:CarePage) {
    val age=DamiAge(ui.today)
    val emergency=page==CarePage.HELP || page==CarePage.ALLERGY
    val compact=emergency && LocalConfiguration.current.screenHeightDp<495
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(White).padding(horizontal=10.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Row(Modifier.heightIn(min=54.dp).clip(Rounded).clickable{ui.popPage()}.padding(horizontal=6.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Pic(Icons.AutoMirrored.Rounded.ArrowBack,Pine,22);GapW(4);Words("返回",17,Pine,true)
            }
            if(compact && LocalDensity.current.fontScale<1.7f) Words(page.title,17,Ink,true,Modifier.weight(1f),center=true)
            else Spacer(Modifier.weight(1f))
            if(emergency)
                Link("急救拨号盘 120",Brick){ui.openEmergencyDialer()}
            else Link("紧急求助",Brick){ui.read(CarePage.HELP)}
        }
        Rule()
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=17.dp)) {
            if(!compact) {
                Gap(14)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Picture(page.picture,48);GapW(12)
                    Words(page.title,25,Ink,true,Modifier.weight(1f))
                }
            }
            Gap(10)
            when(page) {
                CarePage.HANDOVER -> HandoverIndex(ui)
                CarePage.AGE -> GrowthReader(ui,age)
                CarePage.MENU -> MenuReader(ui,age)
                CarePage.SOURCES -> SourcesReader(ui)
                else -> TopicReader(ui,page,age)
            }
            Gap(18)
            Soft("回到照护本",Modifier.fillMaxWidth()){ui.exitBook();ui.tab=2}
            Gap(24)
        }
        // The OS may show a heads-up banner across the top, even when the in-app
        // reminder waits. Keep a second dial action in reach at every scroll position.
        if(page==CarePage.HELP || page==CarePage.ALLERGY) {
            Rule()
            Column(Modifier.fillMaxWidth().background(White).padding(16.dp,8.dp)) {
                Dial120(ui)
            }
        }
    }
}

/** Reveal an answer added below the fold, especially on older phones with large fonts. */
@OptIn(ExperimentalFoundationApi::class)
@Composable fun RevealCareAnswer(key:Any,content:@Composable ()->Unit) {
    val anchor=remember { BringIntoViewRequester() }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(anchor)) { content() }
    LaunchedEffect(key) {
        withFrameNanos { }
        anchor.bringIntoView()
    }
}

@Composable fun GuidanceCard(step:CareStep) {
    Block(bg=if(step.alert)Peach else White,pad=16) {
        Words(step.heading,19,if(step.alert)Brick else Pine,true)
        Gap(5)
        Words(step.body,18)
    }
    Gap(10)
}

@Composable private fun TopicReader(ui:Ui,page:CarePage,age:DamiAge) {
    val topic=careAdvice(page,age)
    val first=topic.steps.first()
    val urgent=first.alert
    if(urgent) GuidanceCard(first)
    val listen=buildString {
        append(page.title+"。")
        topic.steps.forEach { append(it.heading+"。"+it.body) }
    }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Words(if(page==CarePage.HELP)"按实际年龄施救" else "小芽 · "+age.label,16,Muted,true,Modifier.weight(1f))
        Listen(ui,listen)
    }
    Gap(6)
    if(page==CarePage.CLINIC) {
        Block(bg=LightGold,pad=0) {NextRow("儿保和疫苗","查看或记录医院给的预约时间",Icons.Rounded.Event){ui.open(Sheet.Visits)}};Gap()
    }
    RecentCare(ui,page)
    topic.steps.forEachIndexed { i,step ->
        if (i==0 && urgent) return@forEachIndexed
        if (alwaysShowCare(page,i,step)) GuidanceCard(step)
        else {
            Block(pad=12) { MoreInfo(step.heading){ Words(step.body,18) } }
            Gap(8)
        }
    }
    if(topic.home.isNotEmpty()) {
        Block(bg=LightMint,pad=12) {
            MoreInfo("照护小贴士") { Words(topic.home,17) }
        }
        Gap(10)
    }
    if(page==CarePage.DIAPER && ui.who.carer) {
        Soft("记一次换尿布",Modifier.fillMaxWidth()){ui.edit(Kind.DIAPER)}
    }
    if(page==CarePage.BATH && ui.who.carer) {
        Row(horizontalArrangement=Arrangement.spacedBy(9.dp)){
            Soft("记一次洗澡",Modifier.weight(1f)){ui.edit(Kind.BATH)}
            Soft("记一次游泳",Modifier.weight(1f)){ui.edit(Kind.SWIM)}
        }
    }
    if(page==CarePage.ALLERGY) {
        Soft("查看家里常吃的食材",Modifier.fillMaxWidth()){ui.open(Sheet.Foods)}
    }
    if(topic.related.isNotEmpty()) {
        Section("还可以看")
        CareRows(ui,topic.related)
    }
    Gap(10)
    SourceFooter(ui,topic.refs)
}

@Composable private fun RecentCare(ui:Ui,page:CarePage) {
    val info=ui.info
    val disputed=info.clashes.map{it.entry.id}.toSet()
    val usable=info.week.filter{it.done && it.id !in disputed}
    val stats=DayStats(usable.filter{it.day==ui.today})
    val lastMilk=usable.filter{it.kind.milk}.maxWithOrNull(chronological)
    val lastChange=usable.filter{it.diaper}.maxWithOrNull(chronological)
    fun latest(label:String,event:Entry?)=label+"　"+(event?.relativeClock(ui.today) ?: "暂无记录")
    val lines=when(page) {
        CarePage.DIAPER -> listOf(latest("上次换尿布",lastChange),"今天已记换尿布 "+stats.diapers+" 次，便便 "+stats.stools+" 次")
        CarePage.BATH -> listOf(latest("上次洗澡",usable.filter{it.kind==Kind.BATH}.maxWithOrNull(chronological)),
            "近 7 天洗澡 "+usable.count{it.kind==Kind.BATH}+" 次，游泳 "+usable.count{it.kind==Kind.SWIM}+" 次")
        CarePage.MILK -> listOf(latest("上次喝奶",lastMilk))
        else->return
    }
    Block(bg=Sky,pad=14) {
        lines.forEach { Words(it,17,Lake,true) }
        Gap(5)
        if(disputed.isNotEmpty() || info.incomplete) {
            Words("记录还没补齐或有分歧，最近时间不含待核对项，先问家人。",16,Brick,true)
            if(disputed.isNotEmpty())Link("核对家人记录"){ui.open(Sheet.Conflicts)}
        } else Words("只列近 7 天本机已有记录，可能没记全，先和家人核对。",15,Muted)
    }
    Gap()
}

@Composable private fun SourceLinks(ui:Ui,refs:List<Source>) {
    Block(pad=0) {
        refs.distinct().forEachIndexed { i,ref->
            if(i>0)Rule()
            Row(Modifier.fillMaxWidth().clickable{
                ui.external(Intent(Intent.ACTION_VIEW,ref.url.toUri()),"未能打开原文，请检查网络和浏览器")
            }.padding(15.dp),verticalAlignment=Alignment.CenterVertically) {
                Words(ref.title,16,Pine,true,Modifier.weight(1f)); GapW(8)
                Pic(Icons.AutoMirrored.Rounded.OpenInNew,Pine,20,"在浏览器打开")
            }
        }
    }
}

@Composable fun SourceFooter(ui:Ui,refs:List<Source>) {
    var open by remember { mutableStateOf(false) }
    Gap(6)
    Words("日常照护参考，不能代替儿科评估。",15,Muted)
    Link(if(open)"收起参考资料" else "查看这一页的依据"){open=!open}
    if(open) {
        Words("整理于 "+CARE_REVIEWED+"。点击原文需联网，有些为英文或 PDF。",15,Muted);Gap(8)
        SourceLinks(ui,refs)
        Link("所有参考资料"){ui.read(CarePage.SOURCES)}
    }
}

@Composable private fun SourcesReader(ui:Ui) {
    Block(bg=LightMint) {
        Words("最后核对 · "+CARE_REVIEWED,17,Pine,true)
        Gap(7);Words(GROWTH_SCOPE)
        Gap(7);Words("照护建议保存在手机里，按上海日期切换。不会每天上网搜索。只有点原文才会打开浏览器，链接不带小芽的信息。")
    }
    Gap()
    GuidanceCard(CareStep("如何使用","作息和提示内容是演示模板。请根据实际情况调整。"))
    GuidanceCard(CareStep("哪些是我们自己安排的","菜单是用家人确认的食材搭出的午餐点子。哪天吃哪样、两位大人怎么分工是家庭安排。指南提供年龄、喂养、安全原则，不能保证某道菜一定适合。"))
    GuidanceCard(CareStep("看资料时","餐次按中国卫生行业标准 WS/T 678—2020 和国家卫健委喂养评估表。不同国家资料的年龄段、就医电话可能不同，在中国大陆急救拨 120。"))
    Words("下方链接需要联网，部分为英文或 PDF。",16,Muted)
    val sections=listOf(
        "月龄与辅食" to (growthSources+menuSources+listOf(Source.VISITS,Source.OLDER,Source.TODDLER,Source.WATER,Source.CUES,Source.AVOID,Source.CHOKE)),
        "奶瓶、母乳和清洁" to listOf(Source.BOTTLE,Source.STORAGE,Source.FORMULA,Source.BOTTLE_WASH,Source.D3),
        "紧急求助与过敏" to listOf(Source.URGENT,Source.HELP,Source.AIRWAY,Source.COUGH,Source.CALL,Source.REACTION,Source.ANAPHYLAXIS,Source.INFANT_REACTION),
        "洗护和出牙" to listOf(Source.BATH,Source.WEEK,Source.SWIM,Source.DIAPER,Source.RASH,Source.TOOTH,Source.BRUSH,Source.PASTE,Source.TEETH),
        "睡眠和陪玩" to listOf(Source.HOURS,Source.SLEEP,Source.CRY,Source.PLAY,Source.PLAYMAT,Source.HIDE,Source.BOX)
    )
    sections.forEach { (name,refs)->
        var open by remember { mutableStateOf(false) }
        Section(name,if(open)"收起" else "查看 "+refs.distinct().size+" 条") { open=!open }
        if(open)SourceLinks(ui,refs)
        Rule()
    }
}
