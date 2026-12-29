package cn.dami.day

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role as UiRole
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import java.util.concurrent.ConcurrentHashMap

// Small illustrated signs. A text label always sits beside each picture, so the
// decoration does not add a second stop for TalkBack. All shapes are local.
internal enum class Art(val paper: Color) {
    MILK(LightGold), BOWL(LightGold), NAPPY(Sky), POO(Peach), MOON(Lilac), SUN(LightGold),
    HOME(LightMint), PRAM(LightMint), TUB(Sky), TOY(Peach), NOTE(LightMint), CALENDAR(Peach),
    BUDDIES(LightMint), CHECK(Peach), WASH(Sky), HEART(Peach), BOOK(Lilac),
    BELL(LightGold), CLOCK(Sky), POP(LightMint), START(LightGold), RUN(Sky), CELL(LightMint),
    TOOTH(Sky), MEAT(Peach), EGGS(LightGold), FISH(Sky), SHRIMP(Peach), TOFU(LightGold),
    ROOT(LightGold), CARROT(LightGold), PUMPKIN(LightGold), GREENS(LightMint), LEAF(LightMint),
    APPLE(Peach), PEAR(LightMint), BANANA(LightGold)
}

internal val Kind.art:Art get() = when(this) {
    Kind.WAKE,Kind.DIAPER -> Art.NAPPY
    Kind.AWAKE -> Art.SUN
    Kind.POO -> Art.POO
    Kind.BATH,Kind.SWIM,Kind.READY,Kind.BEDPREP -> Art.TUB
    Kind.WASH,Kind.CLEAN -> Art.WASH
    Kind.COOK,Kind.MEAL -> Art.BOWL
    Kind.BACK -> Art.HOME
    Kind.PLAY -> Art.TOY
    Kind.HAND -> Art.BUDDIES
    Kind.STORE -> Art.MILK
    Kind.PLAN -> Art.CLOCK
    else -> when(group) {
        Group.FEED -> Art.MILK
        Group.SLEEP -> Art.MOON
        Group.WALK -> Art.PRAM
        Group.CHECK -> Art.CHECK
        Group.VISIT -> Art.CALENDAR
        else -> Art.NOTE
    }
}

internal val Food.art:Art get()=when(this) {
    Food.RICE,Food.OAT,Food.PORRIDGE,Food.MILLET,Food.PASTA->Art.BOWL
    Food.YAM,Food.POTATO->Art.ROOT
    Food.PORK,Food.BEEF,Food.CHICKEN->Art.MEAT
    Food.EGG->Art.EGGS
    Food.TOFU->Art.TOFU
    Food.SALMON->Art.FISH
    Food.SHRIMP->Art.SHRIMP
    Food.PUMPKIN->Art.PUMPKIN
    Food.CARROT->Art.CARROT
    Food.BROCCOLI->Art.GREENS
    Food.GREENS,Food.SPINACH->Art.LEAF
    Food.APPLE->Art.APPLE
    Food.PEAR->Art.PEAR
    Food.BANANA->Art.BANANA
}

private val outlines = ConcurrentHashMap<String,Path>()
private val umber=Color(0xff523f33)
private val apricot=Color(0xffffb448)
private val salmon=Color(0xffff8972)
private val jade=Color(0xff57c6a5)
private val periwinkle=Color(0xffa7a3ef)
private val water=Color(0xff83cdea)
private val milk=Color(0xfffffdf5)
private val skin=Color(0xffffdab4)
private val bark=Color(0xffac7250)
private val tint=Color(0xffed9d7c)
private fun DrawScope.shape(d:String, fill:Color?=null, line:Color?=umber, w:Float=3f) {
    val path=outlines.getOrPut(d) { PathParser().parsePathString(d).toPath() }
    if (fill!=null) drawPath(path,fill)
    if (line!=null) drawPath(path,line,style=Stroke(w,cap=StrokeCap.Round,join=StrokeJoin.Round))
}
private fun DrawScope.dot(x:Int,y:Int,r:Float,c:Color,border:Boolean=false) {
    val center=Offset(x.toFloat(),y.toFloat())
    drawCircle(c,r,center)
    if(border) drawCircle(umber,r,center,style=Stroke(3f))
}
private fun DrawScope.rect(x:Int,y:Int,w:Int,h:Int,r:Int,c:Color,edge:Boolean=true) {
    val at=Offset(x.toFloat(),y.toFloat())
    val area=Size(w.toFloat(),h.toFloat())
    val corner=CornerRadius(r.toFloat())
    drawRoundRect(c,at,area,corner)
    if(edge) drawRoundRect(umber,at,area,corner,style=Stroke(3f))
}
private fun DrawScope.glint() {
    shape("M60 7 L63 15 L70 18 L63 21 L60 29 L57 21 L50 18 L57 15 Z",apricot,umber,2.4f)
}
private fun DrawScope.sign(art:Art) {
    when(art) {
        Art.MILK -> {
            rotate(21f) {
                shape("M28 23 Q27 19 34 16 L35 11 Q36 4 42 7 Q46 8 45 16 Q53 17 52 23 Z",skin)
                rect(24,26,32,43,9,milk)
                shape("M26 45 Q34 40 40 45 Q47 50 54 45 L54 60 Q54 67 47 67 H33 Q26 67 26 60 Z",Warm,null)
                rect(22,21,36,10,4,jade)
                shape("M25 38 H35 M25 46 H31 M25 54 H35 M25 61 H31",line=umber,w=2.6f)
                shape("M49 36 V46",line=White,w=4f)
            }
        }
        Art.BOWL -> {
            shape("M43 44 L56 23 C52 17 63 4 69 10 Q76 17 63 27 L52 48 Z",salmon)
            shape("M13 40 Q12 29 23 28 Q26 19 36 24 Q46 18 51 28 Q61 29 62 40 Z",milk)
            dot(28,33,3f,apricot);dot(45,32,3f,jade)
            rect(26,58,28,9,4,milk)
            shape("M10 38 H70 Q67 61 40 62 Q14 61 10 38 Z",apricot)
            shape("M15 45 H65",line=milk,w=4f)
            shape("M22 52 Q28 56 33 55",line=milk,w=2.8f)
        }
        Art.NAPPY -> {
            shape("M11 20 Q40 25 69 20 L68 41 Q67 62 40 65 Q13 62 12 41 Z",milk)
            shape("M12 40 Q30 41 30 62 Q14 58 12 40 Z M68 40 Q50 41 50 62 Q66 58 68 40 Z",water)
            shape("M12 29 Q40 34 68 29",line=water,w=5f)
            rect(10,25,17,10,4,jade);rect(53,25,17,10,4,jade)
            shape("M40 51 C23 40 36 34 40 41 C45 34 57 40 40 51 Z",salmon,null)
        }
        Art.POO -> {
            shape("M19 62 C4 61 5 46 18 42 Q12 30 27 27 Q25 20 32 16 Q37 14 38 8 Q55 11 53 27 Q67 29 62 42 C78 47 72 64 61 62 Z",bark)
            shape("M28 26 Q36 30 46 26 M18 42 L24 42 M62 42 L56 42",line=umber,w=2.6f)
            dot(31,43,2.7f,umber);dot(49,43,2.7f,umber)
            shape("M35 50 Q40 55 45 50",line=milk,w=2.8f)
        }
        Art.MOON -> {
            shape("M44 11 A28 28 0 1 0 68 48 Q30 57 44 11 Z",Warm)
            glint(); dot(68,34,3.4f,periwinkle)
            shape("M24 40 Q28 45 32 40",w=2.7f)
            dot(21,47,3f,tint)
        }
        Art.SUN -> {
            repeat(8){i->rotate(i*45f){shape("M40 8 V14",line=Earth,w=4f)}}
            dot(40,40,19f,apricot,true);dot(33,38,2f,umber);dot(47,38,2f,umber)
            shape("M36 45 Q40 49 44 45",w=2.2f)
        }
        Art.HOME -> {
            rect(18,30,44,36,5,milk)
            shape("M8 35 L36 12 Q40 8 44 12 L72 35 L65 42 L40 22 L15 42 Z",salmon)
            rect(31,42,18,24,6,jade);dot(43,54,1.8f,umber)
        }
        Art.PRAM -> {
            shape("M6 22 H14 L20 37 M25 62 L53 46 M55 62 L27 46")
            shape("M40 36 Q43 12 66 12 L68 36 Z",apricot)
            shape("M52 34 Q55 21 66 13",w=2.3f)
            shape("M16 35 H68 Q67 53 43 53 Q20 53 16 35 Z",jade)
            dot(25,61,7f,milk,true);dot(56,61,7f,milk,true)
        }
        Art.TUB,Art.WASH -> {
            dot(19,27,7f,milk,true);dot(32,19,5f,water,true)
            if (art==Art.TUB) {
                shape("M36 37 Q28 26 42 28 Q43 14 55 17 Q62 18 62 28 L69 30 L60 35 L59 41 Z",apricot)
                dot(56,24,1.9f,umber)
            } else glint()
            shape("M21 59 L18 66 M59 59 L62 66",w=4f)
            shape("M12 39 H68 Q67 61 55 62 H25 Q13 61 12 39 Z",water)
            rect(8,34,64,10,5,milk);shape("M23 50 Q24 55 31 55",line=White)
        }
        Art.TOY -> {
            dot(21,22,11f,bark,true);dot(59,22,11f,bark,true)
            dot(40,41,26f,Color(0xffe9b572),true);dot(31,37,2.6f,umber);dot(49,37,2.6f,umber)
            dot(40,49,11f,skin);dot(40,45,3.3f,umber);shape("M40 48 L40 51 Q36 55 34 51 M40 51 Q44 55 46 51",w=2.2f)
        }
        Art.CALENDAR,Art.NOTE,Art.CHECK -> {
            rect(15,16,50,51,8,milk)
            if(art==Art.NOTE) {
                shape("M24 31 H43 M24 41 H36 M24 51 H31")
                shape("M34 62 L38 49 L63 24 L72 33 L47 58 Z",apricot)
                shape("M39 49 L47 57 M58 30 L66 38",w=2.5f)
            } else if(art==Art.CALENDAR) {
                rect(15,15,50,17,5,salmon)
                shape("M28 10 V21 M52 10 V21",w=4f)
                for(x in listOf(27,40,53))for(y in listOf(43,55))dot(x,y,3.5f,if(x==40&&y==43) salmon else Pine)
            } else {
                rect(28,10,24,13,4,apricot)
                shape("M26 44 L36 53 L54 33",line=Pine,w=5.5f)
            }
        }
        Art.BUDDIES -> {
            shape("M8 62 Q10 39 28 39 Q45 39 46 62 Z",apricot)
            dot(27,29,13f,skin,true)
            shape("M34 65 Q35 43 53 43 Q70 43 72 65 Z",jade)
            dot(53,33,13f,skin,true)
            dot(24,29,1.9f,umber);dot(32,29,1.9f,umber);dot(47,33,1.9f,umber);dot(55,33,1.9f,umber)
        }
        Art.HEART -> {
            shape("M40 67 C-22 24 26 -1 40 23 C54 -1 102 24 40 67 Z",salmon)
            shape("M18 38 H29 L35 28 L43 49 L50 38 H62",line=milk,w=4f)
        }
        Art.BOOK -> {
            shape("M9 19 Q25 14 40 23 Q55 14 71 19 V62 Q53 56 40 65 Q27 56 9 62 Z",milk)
            shape("M40 23 V64 M18 30 L31 33 M18 41 L31 44 M49 46 L62 43",w=2.8f)
            shape("M49 17 L49 35 L55 30 L61 34 V14 Z",periwinkle)
        }
        Art.BELL -> {
            dot(40,59,8f,skin,true)
            rect(35,8,10,12,5,apricot)
            shape("M14 57 Q12 53 18 48 Q22 45 22 34 Q22 16 40 16 Q58 16 58 34 Q58 45 62 48 Q68 53 66 57 Z",apricot)
            shape("M32 26 Q28 30 29 36",line=milk,w=4f)
            shape("M9 31 Q9 22 15 17 M71 31 Q71 22 65 17",line=Earth)
        }
        Art.CLOCK -> {
            shape("M9 24 Q10 6 29 12 L13 28 Z M71 24 Q70 6 51 12 L67 28 Z",apricot)
            shape("M26 59 L18 68 M54 59 L62 68",w=4f)
            dot(40,41,25f,water,true);dot(40,41,19f,milk)
            shape("M40 27 V42 L51 46",w=3.7f);dot(40,41,3f,umber)
        }
        Art.POP,Art.RUN -> {
            rect(14,8,38,62,7,milk)
            shape("M29 14 H37 M30 64 H36",w=3.2f)
            if(art==Art.POP){
                rect(23,23,47,30,7,jade)
                dot(34,38,6f,Warm,true);shape("M47 34 H61 M47 42 H55",line=milk)
            } else {
                dot(53,42,18f,jade,true)
                shape("M47 33 L61 42 L47 51 Z",milk,null)
            }
        }
        Art.START -> {
            shape("M15 37 Q15 22 37 26 L51 45 Q57 63 39 66 L37 50 Z",salmon)
            shape("M23 39 Q45 9 67 13 Q70 35 41 57 Z",milk)
            shape("M49 16 Q57 11 67 13 Q69 24 65 31 Z",salmon)
            dot(45,35,6.3f,water,true)
            shape("M19 46 Q8 52 10 70 Q30 68 34 60 Z",apricot)
            shape("M19 61 L23 57",line=milk,w=4f)
        }
        Art.TOOTH -> {
            shape("M40 18 Q19 6 14 25 C10 37 18 39 19 48 Q21 70 29 68 C35 66 32 45 40 46 C48 45 45 67 51 68 C59 69 60 58 62 46 C64 37 72 25 61 17 Q54 11 40 18 Z",milk)
            shape("M26 24 Q31 20 41 25",line=water)
            glint()
        }
        Art.MEAT -> {
            shape("M15 58 Q6 52 13 39 L28 21 C42 6 68 18 69 36 C71 51 51 66 35 66 Q22 66 15 58 Z",salmon)
            shape("M22 51 L37 27 M34 57 L52 23 M49 52 L61 36",line=skin,w=4f)
            shape("M12 44 C28 65 57 55 68 33",line=milk,w=4f)
        }
        Art.EGGS -> {
            shape("M28 13 C10 16 0 62 28 62 C57 62 44 11 28 13 Z",skin)
            shape("M53 23 C34 21 19 64 47 68 C76 72 74 30 53 23 Z",milk)
            dot(51,50,10f,apricot,true)
        }
        Art.FISH -> {
            shape("M9 40 Q24 14 49 25 L59 34 L71 24 L68 40 L71 55 L59 46 Q48 64 27 55 Q17 51 9 40 Z",water)
            shape("M30 28 Q41 41 29 54 M49 34 L41 40 L49 46")
            dot(22,38,3f,umber)
        }
        Art.SHRIMP -> {
            shape("M13 31 C14 5 55 10 65 29 C81 61 38 78 28 56 L14 63 L15 47 L31 48 Q46 58 48 44 Q47 37 31 38 Z",salmon)
            shape("M47 18 L39 36 M62 27 L47 39 M66 44 L49 45 M55 59 L45 51",line=milk)
            dot(28,25,3f,umber)
        }
        Art.TOFU -> {
            shape("M11 29 L37 15 L69 27 V54 L42 67 L11 54 Z",milk)
            shape("M11 29 L42 41 L69 27 M42 41 V67")
            dot(21,43,2f,skin);dot(31,52,2f,skin);dot(55,48,2f,skin)
        }
        Art.ROOT -> {
            shape("M17 61 C4 43 19 34 26 24 C41 3 67 14 68 30 C71 51 31 76 17 61 Z",Color(0xffeaad62))
            dot(48,22,2.7f,bark);dot(25,44,2.7f,bark);dot(49,46,2.7f,bark)
            shape("M19 51 Q18 54 22 57",line=milk)
        }
        Art.CARROT -> {
            shape("M42 24 Q30 2 51 17 Q51 1 60 11 L58 22 Q75 12 68 27 L54 36 Z",jade)
            shape("M11 69 C10 58 28 21 39 20 C52 17 65 35 55 44 C46 53 18 72 11 69 Z",Color(0xfffe973f))
            shape("M31 27 L39 33 M20 44 L27 48 M39 55 L34 49",w=2.3f)
        }
        Art.PUMPKIN -> {
            rect(36,10,9,18,4,jade)
            shape("M40 23 C0 5 -1 76 40 63 C82 75 80 4 40 23 Z",apricot)
            shape("M40 23 C20 15 20 65 40 63 C60 64 60 16 40 23 Z",Color(0xfffd963c))
        }
        Art.GREENS -> {
            shape("M32 68 L33 48 L17 31 L60 29 L46 47 L50 66 Z",Color(0xffb6d987))
            dot(23,34,14f,jade,true);dot(57,34,14f,jade,true);dot(40,24,16f,jade,true)
            shape("M35 55 L27 44 M44 55 L53 44",line=Pine,w=2.6f)
        }
        Art.LEAF -> {
            shape("M25 59 C6 42 23 16 63 11 Q76 46 52 57 Q38 64 25 59 Z",jade)
            shape("M14 68 Q41 40 55 23 M34 47 L32 31 M41 39 L56 38")
        }
        Art.APPLE,Art.PEAR -> {
            shape("M40 30 Q42 16 35 9")
            shape("M41 24 Q43 11 58 12 Q58 24 41 24 Z",jade)
            if (art==Art.APPLE) shape("M40 28 C7 8 3 66 29 68 Q40 64 51 68 C77 66 73 8 40 28 Z",salmon)
            else shape("M40 22 Q49 23 52 36 C76 60 57 69 40 69 C16 69 9 55 28 36 Q31 23 40 22 Z",Color(0xffd0da72))
            shape("M27 39 Q22 43 24 49",line=milk,w=4f)
        }
        Art.BANANA -> {
            shape("M9 49 Q51 59 54 19 L52 11 L61 10 Q74 46 45 62 Q27 72 9 55 Z",apricot)
            shape("M16 56 Q45 63 56 33",line=milk,w=3.8f)
        }
        Art.CELL -> {
            rect(8,22,59,36,7,milk);rect(67,32,6,16,3,apricot)
            rect(14,28,47,24,3,jade,false)
            shape("M44 15 L24 43 H36 L33 63 L53 34 H41 Z",Warm)
        }
    }
}

@Composable internal fun Picture(art:Art, size:Int=52, tile:Boolean=true) {
    val base=Modifier.size(size.dp)
    Canvas(if(tile) base.background(art.paper,RoundedCornerShape((size*.33f).dp))
        .padding((size*.05f).dp) else base) {
        val ratio=this.size.minDimension/80f
        scale(ratio,ratio,Offset.Zero){ sign(art) }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable internal fun MoreInfo(label:String,modifier:Modifier=Modifier,initial:Boolean=false,
    content:@Composable ColumnScope.()->Unit) {
    var open by rememberSaveable(label){ mutableStateOf(initial) }
    // When the last row on a screen expands, make the first few lines
    // visible. Avoid jumping on restore or scrolling to the end of a long list.
    val anchor=remember { BringIntoViewRequester() }
    val preview=with(LocalDensity.current) { 182.dp.toPx() }
    var reveal by remember { mutableStateOf(false) }
    LaunchedEffect(open,reveal) {
        if(open && reveal) {
            withFrameNanos { }
            anchor.bringIntoView(Rect(0f,0f,1f,preview))
            reveal=false
        }
    }
    Column(modifier.fillMaxWidth().bringIntoViewRequester(anchor)) {
        Row(Modifier.fillMaxWidth().heightIn(min=49.dp).clip(RoundedCornerShape(13.dp))
            .semantics { stateDescription=if(open) "已展开" else "已收起" }
            .clickable(role=UiRole.Button,onClickLabel=if(open) "收起" else "展开"){open=!open;reveal=open}
            .padding(horizontal=3.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically) {
            Words(label,17,Pine,true,Modifier.weight(1f))
            Pic(if(open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,Pine,26)
        }
        if(open){content();Gap(8)}
    }
}

// Two spacious columns on normal phones, one row per action with large system type.
internal data class PictureAction(val art:Art,val name:String,val action:()->Unit)
@Composable internal fun PictureGrid(items:List<PictureAction>,height:Int=106) {
    val scale=LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns=if (maxWidth.value/scale<270) 1 else 2
        Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            items.chunked(columns).forEach { group ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    group.forEach { item ->
                        Box(Modifier.weight(1f).fillMaxHeight().heightIn(min=(if(columns==1)74 else height).dp)
                            .clip(RoundedCornerShape(21.dp)).background(White)
                            .clickable(role=UiRole.Button,onClick=item.action)
                            .padding(9.dp),contentAlignment=Alignment.Center) {
                            if (columns==1 || group.size==1) {
                                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                                    Picture(item.art,52);GapW(10)
                                    Words(item.name,19,Ink,true,Modifier.weight(1f))
                                    Pic(Icons.Rounded.ChevronRight,Muted)
                                }
                            } else Column(horizontalAlignment=Alignment.CenterHorizontally) {
                                Picture(item.art,54);Gap(5);Words(item.name,18,Ink,true,center=true)
                            }
                        }
                    }
                }
            }
        }
    }
}
