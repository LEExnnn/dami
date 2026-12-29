package cn.dami.day

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role as WidgetRole
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private class Suggestion(val art:Art, val title:String)
private val suggestions=listOf(
    Suggestion(Art.TOY,"在家陪宝宝玩什么？"),
    Suggestion(Art.BOWL,"辅食做多软合适？"),
    Suggestion(Art.MOON,"睡前怎么让宝宝安静下来？")
)

private fun helpText(kind:String)=when(kind) {
    "connect" -> "请家长用电脑上的外出家庭码，帮这部手机连好家庭。"
    "off","key","credit" -> "请家长检查家里电脑上的问答设置和余额。"
    "update" -> "请家长更新家里电脑上的问答服务。"
    "network" -> "暂时连不上。稍后再试，不会自动重发。"
    "busy" -> "老师正在忙，等一会儿再问吧。"
    "limit" -> "这会儿问得有点多。歇一会儿，或明天再试。"
    "other" -> "请问照护宝宝的事，比如吃饭、睡觉或陪玩。"
    "doctor" -> "这件事请及时问儿科医生。用药按医嘱，别自行加量或补服。"
    "private" -> "请去掉个人资料、号码或链接，再问一次。"
    "age" -> "请先核对手机日期和宝宝月龄。"
    "invalid" -> "请用不超过 400 个字的简短问题，去掉特殊符号。"
    else -> "这次没收到合适的回答。可以换个问法，或先看照护本。"
}

/** No saved-state, history, photos, family identities or record edits in the advice flow. */
@Composable internal fun AskTeacher(ui:Ui) {
    val space=ui.app.space
    val months=DamiAge(ui.today).months
    val scope=rememberCoroutineScope()
    val focus=LocalFocusManager.current
    var question by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf<TeacherReply?>(null) }
    var sentAt by remember { mutableIntStateOf(months) }
    var busy by remember { mutableStateOf(false) }
    var tooLong by remember { mutableStateOf(false) }
    val reason=remember(question,months) { Advisor.check(months,question) }
    val help={ focus.clearFocus();ui.close();ui.read(CarePage.HELP) }
    fun edit(q:String) {
        ui.activity.reader.stop()
        val normalized=q.replace(Regex("[\\r\\n\\t]+")," ")
        tooLong=normalized.codePointCount(0,normalized.length)>Advisor.limit
        if(!tooLong) question=normalized
        answer=null
    }
    fun send() {
        if(busy || question.isBlank() || tooLong)return
        focus.clearFocus()
        ui.activity.reader.stop()
        if(reason=="urgent"){help();return}
        if(reason!=null){answer=TeacherReply(reason);return}
        val text=question.trim()
        sentAt=months
        answer=null
        busy=true
        scope.launch {
            try {
                val response=Advisor.ask(ui.app,space,months,text)
                if(response.kind=="urgent") help() else answer=response
            } finally { busy=false }
        }
    }
    DisposableEffect(ui) { onDispose { ui.activity.reader.stop() } }
    SheetTitle(ui,"AI 育儿老师")
    val reply=answer
    when {
        busy -> {
            Block(bg=LightMint) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(30.dp),color=Pine,strokeWidth=3.dp)
                    GapW(14)
                    Words("正在问老师…",21,Pine,true)
                }
                Gap()
                Words(question,18,Ink,lines=3)
            }
            Gap()
            Words("离开后不会保存回答。",16,Muted)
        }
        reply?.kind=="daily" || reply?.kind=="clarify" -> {
            Words("满 $sentAt 个月 · "+question.trim(),17,Muted,lines=3)
            Gap()
            Block(bg=LightMint,pad=16) {
                Words(reply.answer,21,Ink,true)
                reply.steps.forEachIndexed { i,step ->
                    Gap()
                    Row {
                        Words((i+1).toString(),19,Pine,true,Modifier.width(27.dp))
                        Words(step,19,Ink,modifier=Modifier.weight(1f))
                    }
                }
                Gap(5)
                Listen(ui,reply.speak,"听回答")
            }
            Gap()
            Words("DeepSeek 生成，仅供参考。",16,Muted)
            Gap()
            if(reply.kind=="clarify") {
                Words("把情况补进原问题，再发一次。",17,Pine,true)
                Gap(8)
                Big("补充情况",Modifier.fillMaxWidth()) { edit(question) }
                Link("换个问题") { edit("") }
            } else {
                Big("换个问题",Modifier.fillMaxWidth()){edit("")}
                Link("补充原问题") {edit(question)}
            }
        }
        else -> {
            if(question.isBlank() && !tooLong) {
                Words("点一个想问的",18,Ink,true)
                Gap(8)
                suggestions.forEach { item ->
                    Row(Modifier.fillMaxWidth().heightIn(min=61.dp)
                        .clip(RoundedCornerShape(18.dp)).background(Paper)
                        .clickable(role=WidgetRole.Button){focus.clearFocus();edit(item.title)}
                        .padding(horizontal=12.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically) {
                        Picture(item.art,44)
                        GapW(11)
                        Words(item.title,18,Ink,true,Modifier.weight(1f))
                        GapW(4)
                        Pic(Icons.Rounded.ChevronRight,Pine)
                    }
                    Gap(8)
                }
            }
            OutlinedTextField(question,::edit,Modifier.fillMaxWidth(),
                textStyle=TextStyle(color=Ink,fontSize=20.sp,lineHeight=29.sp),
                label={Words(if(question.isBlank())"也可以自己写" else "我的问题",16,Pine)},
                placeholder={Words("想问什么？",17,Muted)},
                minLines=2,maxLines=5,shape=RoundedCornerShape(17.dp),
                keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done,autoCorrectEnabled=false),
                keyboardActions=KeyboardActions(onDone={focus.clearFocus()}))
            Gap(12)
            when {
                reason=="urgent" -> {
                    Words("如有紧急情况，请立即拨打 120。",19,Brick,true)
                    Gap(8)
                    Big("查看紧急求助",Modifier.fillMaxWidth(),color=Brick,action=help)
                }
                tooLong || (reason!=null && (question.isNotBlank() || reason=="age")) -> {
                    val code=if(tooLong)"invalid" else reason!!
                    Block(bg=LightGold,pad=14) {
                        Words(helpText(code),18,Ink,true)
                        Words("这次问题没有发出。",16,Earth)
                    }
                    if(code=="doctor") Link("儿保带什么去问"){ui.close();ui.read(CarePage.CLINIC)}
                    Soft("换个问题",Modifier.fillMaxWidth()){edit("")}
                }
                reply!=null -> {
                    Block(bg=LightGold,pad=14){Words(helpText(reply.kind),18,Ink,true)}
                    Gap()
                    if(reply.kind in setOf("connect","off","key","credit","update")) {
                        Big("先看照护本",Modifier.fillMaxWidth()){ui.close()}
                        Link("换个问题"){edit("")}
                    } else {
                        Soft("改一改再问",Modifier.fillMaxWidth(),Icons.Rounded.Edit){edit(question)}
                        Link("换个问题"){edit("")}
                    }
                }
                else -> {
                    Block(bg=LightMint,pad=13) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Pic(Icons.Rounded.CheckCircle,Pine,23);GapW(8)
                            Words("只发月龄（满 $months 个月）和问题",18,Pine,true,Modifier.weight(1f))
                        }
                        Gap(4)
                        Words("请别写姓名、住址、电话。打卡不会发给 AI。",16,Muted)
                    }
                    Gap()
                    Big("发给 DeepSeek",Modifier.fillMaxWidth(),enabled=question.isNotBlank()){send()}
                    Gap(6)
                    Words("AI 建议仅供参考，生病用药请问医生。",15,Muted,modifier=Modifier.fillMaxWidth(),center=true)
                    if(question.isNotBlank()) Link("换个问题"){edit("")}
                }
            }
        }
    }
    if(reason!="urgent") Link("紧急求助",Brick,help)
}
