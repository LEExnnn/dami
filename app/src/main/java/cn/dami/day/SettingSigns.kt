package cn.dami.day

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.semantics.Role as UiRole
import androidx.compose.ui.unit.dp

internal data class Sign(val title:String, val art:Art, val status:String,
    val accepted:Boolean, val warning:Boolean=false)

@Composable internal fun StepSigns(signs:List<Sign>, chosen:Int, onlyMissing:Boolean=false, onSelect:(Int)->Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack=maxWidth.value / LocalDensity.current.fontScale < 282
        if (stack) {
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                signs.forEachIndexed { i, sign -> SignTile(Modifier.fillMaxWidth(),sign,i==chosen,true,onlyMissing){onSelect(i)} }
            }
        } else {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                signs.forEachIndexed { i, sign -> SignTile(Modifier.weight(1f).fillMaxHeight(),sign,i==chosen,false,onlyMissing){onSelect(i)} }
            }
        }
    }
}

@Composable private fun SignTile(modifier:Modifier,sign:Sign,active:Boolean,stack:Boolean,onlyMissing:Boolean,onSelect:()->Unit) {
    val shape=RoundedCornerShape(16.dp)
    val ink=when {sign.warning->Brick; active || sign.accepted -> Pine; else -> Muted}
    val frame=modifier.clip(shape).background(when {sign.warning -> Peach; active -> LightMint; else -> Paper})
        .then(if(active) Modifier.border(2.dp,ink,shape) else Modifier)
        .semantics { selected=active }
        .then(if (onlyMissing && (active || sign.accepted)) Modifier else Modifier.clickable(role=UiRole.Button,onClick=onSelect))
        .padding(horizontal=5.dp,vertical=7.dp)
    if (stack) {
        Row(frame.heightIn(min=42.dp),verticalAlignment=Alignment.CenterVertically) {
            Picture(sign.art,40,false);GapW(6)
            Words(sign.title,17,ink,true,Modifier.weight(1f))
            if (sign.status.isNotEmpty()) Words(sign.status,15,ink,modifier=Modifier.weight(.74f),center=true)
        }
    } else {
        Column(frame,horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
            Picture(sign.art,44,false)
            Words(sign.title,16,ink,true,center=true)
            if(sign.status.isNotEmpty()) Words(sign.status,14,ink,center=true)
        }
    }
}

/** A non-interactive illustration of the destination. No simulated live
 * switches. Each row pairs an action verb with the name visible in Settings. */
@Composable internal fun Wayfinding(routes:List<Pair<String,String>>) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(Paper)
        .padding(horizontal=13.dp,vertical=7.dp)) {
        for ((i,row) in routes.withIndex()) {
            if (i>0) Rule()
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp).padding(vertical=6.dp),
                verticalAlignment=Alignment.CenterVertically) {
                val icon=when(row.first) {
                    "搜" -> Icons.Rounded.Search
                    "开" -> Icons.Rounded.ToggleOn
                    "选" -> Icons.Rounded.CheckCircle
                    else -> Icons.Rounded.TouchApp
                }
                Pic(icon,Pine,26);GapW(7);Words(row.first,17,Pine,true);GapW(10)
                Words(row.second,18,Ink,true,Modifier.weight(1f))
            }
        }
    }
}

internal val PowerStep.sign get()=when(this) {
    PowerStep.START->Art.START
    PowerStep.BACKGROUND->Art.RUN
    PowerStep.BATTERY->Art.CELL
}
internal val SetupStep.sign get()=when(this) {
    SetupStep.ENABLE,SetupStep.NOTICE -> Art.BELL
    SetupStep.CLOCK -> Art.CLOCK
    SetupStep.CARD -> Art.POP
}
internal fun SetupCheck.route(step:SetupStep): List<Pair<String,String>> = when(step) {
    SetupStep.NOTICE -> when(notices) {
        NoticeAccess.PERMISSION -> listOf("点" to "允许")
        NoticeAccess.CHANNEL -> listOf("开" to "小芽的日常提醒")
        else -> listOf("开" to "允许通知")
    }
    SetupStep.CLOCK -> listOf("开" to "允许设置闹钟和提醒")
    SetupStep.CARD -> listOf("选" to "小芽日记", "开" to "悬浮窗 / 在上层显示")
    SetupStep.ENABLE -> emptyList()
}

internal fun PowerStep.route(brand:PhoneBrand,page:PowerPage?): List<Pair<String,String>> = buildList {
    if(page==PowerPage.SETTINGS || page==null) add("搜" to searchWord(brand))
    if(page==PowerPage.APP_INFO) add("点" to "电池 / 耗电管理")
    if(page==PowerPage.OPTIMIZATION_LIST) add("选" to
        if(android.os.Build.VERSION.SDK_INT>=35) "小芽日记" else "所有应用 → 小芽日记")
    else if(page!=PowerPage.APP_INFO && page!=PowerPage.APP_BATTERY) add("选" to "小芽日记")
    when(this@route) {
        PowerStep.START -> add("开" to "自启动")
        PowerStep.BACKGROUND -> add("开" to when {
            brand.vivoFamily && page==PowerPage.BACKGROUND_LIST -> "允许后台高耗电"
            brand.vivoFamily -> "允许后台高耗电 / 允许后台使用"
            else -> "允许后台活动 / 允许后台使用"
        })
        PowerStep.BATTERY -> {
            if(android.os.Build.VERSION.SDK_INT>=35 && (page==PowerPage.APP_BATTERY || page==PowerPage.OPTIMIZATION_LIST))
                add("点" to "允许后台使用（如有）")
            add("选" to "不优化 / 无限制")
        }
    }
}
