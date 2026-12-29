package cn.dami.day

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.FactCheck
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*

val Paper = Color(0xFFFBF9F3)
val Ink = Color(0xFF213832)
val Muted = Color(0xFF586A64)
val Pine = Color(0xFF14634F)
val LightMint = Color(0xFFE2F3E8)
val Warm = Color(0xFFFFE5A7)
val LightGold = Color(0xFFFFF3D6)
val Earth = Color(0xFF874518)
val Lilac = Color(0xFFECE8FB)
val Grape = Color(0xFF594D8E)
val Peach = Color(0xFFFFECE4)
val Brick = Color(0xFF9E422B)
val Line = Color(0xFFE5E9E2)
val Sky = Color(0xFFE4F2FC)
val Lake = Color(0xFF225F83)
val White = Color.White
val Rounded = RoundedCornerShape(22.dp)

@Composable fun FamilyTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme=lightColorScheme(primary=Pine, onPrimary=White, secondary=Pine, background=Paper,
        surface=White,onSurface=Ink,onBackground=Ink, primaryContainer=LightMint, onPrimaryContainer=Ink,
        surfaceContainerLow=Paper,outline=Muted,error=Brick)) {
        CompositionLocalProvider(LocalContentColor provides Ink, content=content)
    }
}

@Composable fun Words(text: String, size: Int=17, color: Color=Ink, bold: Boolean=false, modifier: Modifier=Modifier,
                     center: Boolean=false, lines: Int=Int.MAX_VALUE) {
    Text(text,modifier,color=color,fontSize=size.sp,fontWeight=if(bold) FontWeight.Bold else FontWeight.Normal,
        lineHeight=(size*1.40f).sp, textAlign=if(center) TextAlign.Center else TextAlign.Start,
        maxLines=lines,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

@Composable fun Mascot(size: Dp, modifier: Modifier=Modifier) {
    Image(painterResource(R.drawable.dami),contentDescription="小苗",modifier=modifier.size(size))
}

@Composable fun Pic(icon: ImageVector,tint: Color=Pine,size: Int=24,desc: String?=null) =
    Icon(icon,desc,Modifier.size(size.dp),tint=tint)

@Composable fun Spot(icon: ImageVector, bg: Color=LightMint, fg: Color=Pine, size: Int=46) {
    Box(Modifier.size(size.dp).background(bg,RoundedCornerShape((size*0.35f).dp)),contentAlignment=Alignment.Center) {
        Pic(icon,fg,(size*0.56f).toInt())
    }
}
val Kind.icon: ImageVector get() = when(this) {
    Kind.WAKE,Kind.DIAPER -> Icons.Rounded.DryCleaning
    Kind.BATH,Kind.SWIM,Kind.READY,Kind.BEDPREP -> Icons.Rounded.Bathtub
    Kind.POO -> Icons.Rounded.WaterDrop
    Kind.MEAL,Kind.COOK -> Icons.Rounded.RamenDining
    Kind.WASH,Kind.CLEAN -> Icons.Rounded.Wash
    Kind.BACK -> Icons.Rounded.Cottage
    Kind.AWAKE -> Icons.Rounded.WbSunny
    Kind.PLAY -> Icons.Rounded.Toys
    Kind.HAND -> Icons.Rounded.Diversity3
    Kind.STORE -> Icons.Rounded.Kitchen
    else -> when(group) {
        Group.FEED -> Icons.Rounded.LocalDrink
        Group.SLEEP -> Icons.Rounded.Bedtime
        Group.WALK -> Icons.Rounded.Stroller
        Group.CHECK -> Icons.AutoMirrored.Rounded.FactCheck
        Group.VISIT -> Icons.Rounded.Event
        Group.NOTE -> Icons.Rounded.EditNote
        else -> Icons.Rounded.Favorite
    }
}
val Group.colors get() = when(this) {
    Group.FEED -> LightGold to Earth
    Group.SLEEP -> Lilac to Grape
    Group.WALK -> LightMint to Pine
    Group.VISIT,Group.CHECK -> Peach to Brick
    Group.NOTE -> LightMint to Pine
    else -> Sky to Lake
}
@Composable fun KindSpot(kind: Kind,size: Int=44) {
    Picture(kind.art,size)
}

@Composable fun Block(modifier: Modifier=Modifier,bg: Color=White,pad: Int=18, action: (() -> Unit)?=null,
                      content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(Rounded).background(bg)
        .then(if(action!=null) Modifier.clickable { action() } else Modifier)
        .padding(pad.dp),content=content)
}

@Composable fun Big(label: String,modifier: Modifier=Modifier,icon: ImageVector?=null,
                    color: Color=Pine,fg: Color=White,enabled: Boolean=true,action: () -> Unit) {
    Button(onClick=action,enabled=enabled,modifier=modifier.heightIn(min=56.dp),
        shape=RoundedCornerShape(17.dp),contentPadding=PaddingValues(horizontal=10.dp,vertical=12.dp),
        colors=ButtonDefaults.buttonColors(containerColor=color,contentColor=fg)) {
        if(icon!=null){ Pic(icon,if(enabled) fg else Muted,23); GapW(7) }
        Words(label,19,if(enabled) fg else Muted,true,center=true)
    }
}
@Composable fun Soft(label: String, modifier: Modifier=Modifier, icon: ImageVector?=null, action: () -> Unit) =
    Big(label,modifier,icon,LightMint,Pine,action=action)

@Composable fun Link(label: String, color: Color=Pine, action: () -> Unit) {
    TextButton(onClick=action,modifier=Modifier.heightIn(min=48.dp),contentPadding=PaddingValues(7.dp)){
        Words(label,16,color,true,center=true)
    }
}
@Composable fun Choice(label: String,selected: Boolean,modifier: Modifier=Modifier,action: ()->Unit) {
    val shape=RoundedCornerShape(14.dp)
    Box(modifier.heightIn(min=49.dp).clip(shape).background(if(selected) LightMint else Paper)
        .border(if(selected) 2.dp else 1.dp,if(selected) Pine else Line,shape)
        .clickable(onClick=action).padding(11.dp,9.dp),contentAlignment=Alignment.Center){
        Words(label,17,if(selected) Pine else Ink,selected,center=true)
    }
}
@Composable fun Tag(text: String, bg: Color=LightMint, fg: Color=Pine) {
    Words(text,14,fg,true,Modifier.background(bg,RoundedCornerShape(10.dp)).padding(9.dp,5.dp))
}
@Composable fun Section(title: String,more: String?=null,action: ()->Unit={}) {
    Row(Modifier.fillMaxWidth().heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically) {
        Words(title,21,Ink,true,Modifier.weight(1f))
        if(more!=null) Link(more,action=action)
    }
}
@Composable fun NextRow(title: String, desc: String, icon: ImageVector,action: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick=action).padding(horizontal=16.dp,vertical=15.dp),
        verticalAlignment=Alignment.CenterVertically) {
        val art=when(icon) {
            Icons.Rounded.Schedule,Icons.Rounded.Alarm -> Art.CLOCK
            Icons.Rounded.NotificationsActive -> Art.BELL
            Icons.Rounded.Restaurant -> Art.BOWL
            Icons.Rounded.PhoneAndroid -> Art.RUN
            Icons.Rounded.SwitchAccount -> Art.BUDDIES
            Icons.Rounded.Event -> Art.CALENDAR
            else -> null
        }
        if(art!=null) Picture(art,48) else Spot(icon)
        GapW(12)
        Column(Modifier.weight(1f)) {
            Words(title,18,Ink,true)
            if(desc.isNotEmpty()){ Gap(3); Words(desc,15,Muted) }
        }
        Pic(Icons.Rounded.ChevronRight,Muted)
    }
}
@Composable fun Toggle(title: String,desc: String,checked: Boolean,onToggle: (Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical=10.dp), verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Words(title,18,Ink,true)
            if(desc.isNotEmpty()) Words(desc,15,Muted)
        }
        GapW(12)
        Switch(checked,onCheckedChange=onToggle,modifier=Modifier.semanticsLabel(title))
    }
}
private fun Modifier.semanticsLabel(label: String): Modifier = this.semantics { contentDescription = label }
@Composable fun Gap(n: Int=12) = Spacer(Modifier.height(n.dp))
@Composable fun GapW(n: Int=12) = Spacer(Modifier.width(n.dp))
@Composable fun Rule() = HorizontalDivider(color=Line, thickness=1.dp)
@Composable fun Head(title: String,minor: String) {
    Gap(15); Words(title,29,Ink,true); Gap(3); Words(minor,16,Muted); Gap(17)
}
@Composable fun Tip(text: String, caution: Boolean=false) {
    Row(Modifier.fillMaxWidth().background(if(caution) LightGold else LightMint,RoundedCornerShape(15.dp))
        .padding(13.dp),verticalAlignment=Alignment.Top) {
        val color=if(caution) Earth else Pine
        Pic(if(caution) Icons.Rounded.Info else Icons.Rounded.Favorite,color,20)
        GapW(9)
        Words(text,16,color,modifier=Modifier.weight(1f))
    }
}
@Composable fun XButton(action: ()->Unit) {
    IconButton(onClick=action,modifier=Modifier.size(48.dp).background(Paper,CircleShape)){
        Pic(Icons.Rounded.Close, Ink,24,"关闭")
    }
}
