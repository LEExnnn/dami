package cn.dami.day

import java.time.LocalDate
import cn.dami.day.Food.*

/** A second helping logged as a separate event can never move the scheduled noon meal.
 * Existing v1.1 phones display the marker in the note's summary. */
const val EXTRA_FOOD = "另一次辅食"
val Entry.extraFood get() = kind==Kind.NOTE && detail==EXTRA_FOOD
val Entry.foodRecord get() = done && (kind==Kind.MEAL || extraFood)

enum class FoodGroup(val label:String) {
    STAPLE("主食"), MAIN("肉、鱼、蛋和豆类"), VEG("蔬菜"), FRUIT("水果")
}

enum class Food(val key:String,val label:String,val group:FoodGroup,val prep:String) {
    RICE("ri","强化铁米粉",FoodGroup.STAPLE,"看清包装配料，按说明现调，别装进奶瓶里喂。"),
    OAT("oa","强化铁燕麦粉",FoodGroup.STAPLE,"选已吃惯的婴儿谷粉，检查配料，按包装说明现调。"),
    PORRIDGE("co","小芽稠粥",FoodGroup.STAPLE,"把米粒煮到开花、能压烂，留住米粒，别只舀米汤。"),
    MILLET("mi","小米小芽粥",FoodGroup.STAPLE,"两种米都要吃惯。一起小火熬软，压开米粒，保留稠粥。"),
    PASTA("pa","小麦面条",FoodGroup.STAPLE,"查配料中是否另含蛋等食物。选无额外加盐的面，煮软切短，再按能力压碎。"),
    POTATO("po","土豆",FoodGroup.STAPLE,"去皮蒸透，压散调软，不给干黏的团块。"),
    YAM("ya","山药",FoodGroup.STAPLE,"去皮蒸熟，压碎调软，不给黏团或圆片。"),
    PORK("pk","瘦猪肉",FoodGroup.MAIN,"剔筋去骨，切小煮透，加少量温水打细，或按能力剁成湿润细末。"),
    BEEF("be","瘦牛肉",FoodGroup.MAIN,"剔掉筋膜，切小煮透，打细或剁成湿润细末，检查没有筋条。"),
    CHICKEN("ch","鸡肉",FoodGroup.MAIN,"去皮去骨，切小煮透，处理成湿润细泥或碎末，别留长丝。"),
    EGG("eg","全熟鸡蛋",FoodGroup.MAIN,"蛋白和蛋黄都要已适应。煮至全熟，压碎调润，不给整块干蛋黄。"),
    TOFU("to","嫩豆腐",FoodGroup.MAIN,"先核对大豆和包装配料。煮透，压成小软碎，不整块喂。"),
    SALMON("sa","三文鱼",FoodGroup.MAIN,"选家人确认过的鱼种，去皮去刺，蒸到全熟后再逐点查刺，碾碎。"),
    SHRIMP("sh","虾仁",FoodGroup.MAIN,"核对具体虾种。去头、尾和外壳，彻底做熟，打细或剁碎，不留整颗。"),
    PUMPKIN("pu","南瓜",FoodGroup.VEG,"去皮去籽，蒸软后压烂。"),
    CARROT("ca","胡萝卜",FoodGroup.VEG,"洗净去皮，蒸到一压就烂，做泥或细碎，不切硬圆片。"),
    BROCCOLI("br","西兰花",FoodGroup.VEG,"洗净取嫩花，煮软剁碎，去掉硬梗。"),
    GREENS("gr","小油菜",FoodGroup.VEG,"洗净取嫩叶，煮熟再切细、压碎，不留长纤维。"),
    SPINACH("sp","菠菜",FoodGroup.VEG,"洗净取嫩叶，煮透后打细或剁碎，不留长菜梗。"),
    PEAR("pe","梨",FoodGroup.FRUIT,"去皮去核，蒸软压烂。"),
    APPLE("ap","苹果",FoodGroup.FRUIT,"去皮去核，蒸软压烂，不咬硬块。"),
    BANANA("ba","香蕉",FoodGroup.FRUIT,"挑熟软的，去皮压碎，不切成圆片。");
    val seafood get() = this==SALMON || this==SHRIMP
}

fun Iterable<Food>.foodNames() = joinToString("、"){it.label}.ifBlank{"无"}

/** Plan.detail continues to carry the six existing time fields. Only the previously
 * unused note holds this bounded vocabulary. Unknown/malformed data must never
 * silently permit a food, or get overwritten by a different app version. */
data class Pantry(val familiar:Set<Food> = emptySet(),val pause:Set<Food> = emptySet()) {
    init { require(familiar.intersect(pause).isEmpty()) }
    private fun codes(set:Set<Food>)=Food.entries.filter{it in set}.joinToString(","){it.key}
    fun encode() = "foods1|"+codes(familiar)+"|"+codes(pause)
    fun summary() = "已确认　"+familiar.foodNames()+"\n暂不吃　"+pause.foodNames()
    fun pick(food:Food,blocked:Boolean):Pantry {
        val set=if(blocked) pause else familiar
        val updated=if(food in set) set-food else set+food
        return if(blocked) Pantry(familiar-food,updated) else {
            if(food in pause)this else Pantry(updated,pause)
        }
    }
    val empty get() = familiar.isEmpty() && pause.isEmpty()

    // If a rice item is paused we cannot tell whether rice or another ingredient
    // is in question. Withhold mixed rice dishes too, even if previously familiar.
    val allowed get() = Food.entries.filter { food ->
        food in familiar && food !in pause &&
            !(food in riceItems && pause.any { it in riceItems }) &&
            !(food==Food.PASTA && Food.EGG in pause)
    }
    companion object {
        private val riceItems=setOf(Food.RICE,Food.PORRIDGE,Food.MILLET)
        fun decode(note:String?):Pantry? {
            if(note.isNullOrEmpty())return Pantry()
            val parts=note.split('|')
            if(parts.size!=3 || parts[0]!="foods1")return null
            fun parse(s:String):Set<Food> = if(s=="") emptySet() else
                s.split(',').map{token->Food.entries.first{it.key==token}}.toSet()
            return runCatching {
                val ok=parse(parts[1])
                val avoid=parse(parts[2])
                if(ok.size!=parts[1].split(',').count{it.isNotEmpty()} ||
                    avoid.size!=parts[2].split(',').count{it.isNotEmpty()} ||
                    parts.drop(1).any{it.isNotEmpty() && it.split(',').any(String::isEmpty)}) null
                else Pantry(ok,avoid)
            }.getOrNull()
        }
    }
}

fun kitchenSetting(old:Entry?,pantry:Pantry,who:Role):Entry {
    require(who.planner && (old==null || old.kind==Kind.PLAN && !old.deleted))
    require(Pantry.decode(old?.note)!=null)
    val original=old ?: defaultPlan(who)
    return original.copy(by=who,note=pantry.encode())
}
fun timeSetting(old:Entry?,plan:Plan,who:Role):Entry {
    require(who.planner)
    return Entry(LocalDate.of(2000,1,1),Kind.PLAN,0,who,note=old?.note.orEmpty(),detail=plan.encode())
}

/** Adapt the preparation, never the ingredient permissions, to a later stage. */
fun Food.prepareFor(stage:AgeBand):String {
    if(stage !in setOf(AgeBand.MOVE,AgeBand.YEAR,AgeBand.TODDLER))return prep
    val older=stage.since>=12
    return when(this) {
        PORRIDGE,MILLET -> (if(this==MILLET)"两种米都确认吃惯。 " else "")+
            if(older)"大人加调料前分出一份。按咀嚼能力做湿润软饭，压松米粒，别捏成饭团。"
            else "把粥熬软烂，逐步少压几下米粒，能用牙床压碎再试。"
        PASTA -> "先查配料，选无额外加盐的面。煮软、剪短，试试让小芽用小勺舀，不留长面。"
        PORK,BEEF,CHICKEN -> "去皮、去筋、去骨，剁成细末煮透，拌少量汤汁保持湿软。"+if(older)"别给有筋的肉块或整颗肉丸。" else "按吞咽能力压碎，不留长丝。"
        EGG -> "确认蛋白蛋黄都适应。用水蒸到中心全熟，压成小软碎，放到温热再用小勺喂。"
        SALMON -> "去皮去刺，蒸到全熟，拨成细碎鱼肉，再逐点挑刺。"
        SHRIMP -> "去头尾和壳，查清虾种，彻底做熟、剁成细末，拌软。不留整虾或弹韧的虾块。"
        CARROT,PUMPKIN -> "洗净去皮去籽，蒸软到一压就烂，压成小软碎，别切成硬圆片。"
        BROCCOLI -> "洗净嫩花，去掉硬梗，蒸软后拆成能轻松压烂的小份。"
        else -> prep
    }
}

data class LunchIdea(val date:LocalDate,val staple:Food,val main:Food,val greens:Food?,val fruit:Food?) {
    val food get() = listOfNotNull(staple,main,greens)
    val name get() = food.joinToString(" · "){it.label}
    val band get() = DamiAge(date).band
    val steps get() = buildList {
        add("先洗手，生熟分开。"+staple.label+"　"+staple.prepareFor(band))
        add(main.label+"　"+main.prepareFor(band))
        if(greens!=null)add(greens.label+"　"+greens.prepareFor(band))
        add(band.texture+" 放到温热，坐稳再喂，大人全程看着。")
        add(MEAL_HYGIENE)
    }
}

private fun List<Food>.forDay(day:Long):Food? = if(isEmpty())null else get(day.mod(size))

/** The calendar anchors the rotation across phones, without random reshuffles.
 * Fish and shrimp get two possible slots, never used to fill every day.
 * This is a recipe rotation, not a prescription or a weekly intake target. */
fun lunchOn(date:LocalDate,pantry:Pantry):LunchIdea? {
    if(!DamiAge(date).band.inGuide)return null
    val allowed=pantry.allowed
    val day=date.toEpochDay()
    val rotation=day+3 // 1970-01-01 was a Thursday
    val dow=date.dayOfWeek.value
    val sea=allowed.filter{it.seafood}
    val seafoodDay=if(sea.isEmpty()) null else when(dow) {
        2->sea.first()
        5->sea.getOrNull(1) ?: sea.first()
        else->null
    }
    val main=seafoodDay ?: allowed.filter{it.group==FoodGroup.MAIN && !it.seafood}.forDay(
        if(sea.isEmpty())rotation else (rotation/7)*5 + (dow-1) - (if(dow>2)1 else 0) - (if(dow>5)1 else 0)
    ) ?: return null
    val base=allowed.filter{it.group==FoodGroup.STAPLE}.forDay(rotation) ?: return null
    val vegetables=allowed.filter{it.group==FoodGroup.VEG}.forDay(rotation)
    val fruits=allowed.filter{it.group==FoodGroup.FRUIT}.forDay(rotation)
    return LunchIdea(date,base,main,vegetables,fruits)
}

// An optional different main for families who have already agreed on another meal.
// No calendar entry, no extra seafood, and no automatic meal-count decision.
fun alternateOn(date:LocalDate,pantry:Pantry):LunchIdea? {
    val first=lunchOn(date,pantry) ?: return null
    val different=pantry.allowed.filter{it.group==FoodGroup.MAIN && !it.seafood && it!=first.main}
        .forDay(date.toEpochDay()) ?: return null
    fun alternative(group:FoodGroup,initial:Food?)=pantry.allowed.filter{it.group==group && it!=initial}
        .forDay(date.toEpochDay()) ?: initial
    return LunchIdea(date,alternative(FoodGroup.STAPLE,first.staple) ?: first.staple,
        different,alternative(FoodGroup.VEG,first.greens),null)
}

fun menuWeek(today:LocalDate,pantry:Pantry) = (0L..6L).map { d->
    val day=today.plusDays(d)
    day to lunchOn(day,pantry)
}

fun mealPanelSummary(age:DamiAge,pantry:Pantry?,hold:Boolean) = when {
    !age.band.inGuide -> age.band.rhythm
    hold -> "食材还没核对好，先问家人"
    pantry==null -> "食材清单版本不同，请核对"
    pantry.empty -> "先看做法示例，和家长确认食材"
    else -> lunchOn(age.day,pantry)?.name ?: "已选食材还搭不出今天的一餐"
}

// Separate from the family's pantry. A sample never populates an actual meal, field or record.
private val exampleOnly = Pantry(setOf(Food.RICE,Food.PORRIDGE,Food.PORK,Food.BEEF,Food.CHICKEN,
    Food.PUMPKIN,Food.CARROT,Food.GREENS,Food.BROCCOLI))
fun menuExample(day:LocalDate,pantry:Pantry?,hold:Boolean):LunchIdea? =
    if(!hold && pantry?.empty==true) lunchOn(day,exampleOnly) else null

fun appendActual(note:String,food:Food):String? {
    val next=when {
        note.isBlank()->food.label
        else ->note.trimEnd()+"、"+food.label
    }
    return next.takeIf{it.length<=400}
}
