package cn.dami.day

import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

val china: ZoneId = ZoneId.of("Asia/Shanghai")
fun now(): ZonedDateTime = ZonedDateTime.now(china)
fun ZonedDateTime.minOfDay() = hour * 60 + minute
fun LocalDate.at(minute: Int): Long = atStartOfDay(china).plusMinutes(minute.toLong()).toInstant().toEpochMilli()
fun LocalDate.label(): String = format(DateTimeFormatter.ofPattern("M月d日  EEEE", Locale.CHINA))
fun clock(minute: Int): String = String.format(Locale.ROOT, "%02d:%02d", minute.mod(1440) / 60, minute.mod(60))
fun uid(): String = UUID.randomUUID().toString()

enum class Role(val code: String, val label: String, val intro: String) {
    CAREONE("careone", "照护甲", "照顾小芽，记下吃睡"),
    CARETWO("caretwo", "照护乙", "协作照护，记录日常"),
    VIEWER("viewer", "观察员", "随时看看小芽"),
    OWNERONE("ownerone", "管理甲", "查看记录，管理预约"),
    OWNERTWO("ownertwo", "管理乙", "查看记录，管理预约");

    val carer get() = this == CAREONE || this == CARETWO
    val planner get() = this != VIEWER
    fun canEdit(kind: String) = if (kind in setOf("plan", "visit")) planner else carer
    companion object {
        fun from(code: String?) = entries.firstOrNull { it.code == code }
    }
}

enum class Group { CARE, FEED, SLEEP, WALK, PREP, NOTE, CHECK, VISIT }
enum class Kind(val code: String, val title: String, val group: Group, val scheduled: Boolean = true) {
    WAKE("wake", "起床换尿布", Group.CARE),
    READY("ready", "换衣洗脸", Group.CARE),
    CHECK_A("ad", "核对项目甲", Group.CHECK),
    FIRST("first", "早上喝奶", Group.FEED),
    WASH("wash", "清洗奶具", Group.PREP),
    NAP("nap", "睡晨觉", Group.SLEEP),
    WALK("walk", "上午出去玩", Group.WALK),
    COOK("cook", "准备辅食", Group.PREP),
    BACK("back", "回家吃辅食", Group.WALK),
    MEAL("meal", "中午吃辅食", Group.FEED),
    NOON("noon", "午间喝奶", Group.FEED),
    CLEAN("clean", "清洗碗勺和奶瓶", Group.PREP),
    LUNCHNAP("lunchNap", "睡午觉", Group.SLEEP),
    AFTERWALK("afterWalk", "午后散步", Group.WALK),
    CHECK_B("d3", "核对项目乙", Group.CHECK),
    AFTER("after", "下午喝奶", Group.FEED),
    STROLL("stroll", "傍晚出去转转", Group.WALK),
    DUSK("dusk", "睡黄昏觉", Group.SLEEP),
    PLAY("play", "陪玩爬爬垫", Group.CARE),
    BEDPREP("bedPrep", "洗脸换睡衣", Group.CARE),
    LAST("last", "睡前喝奶", Group.FEED),
    BED("bed", "晚上入睡", Group.SLEEP),
    STORE("store", "整理明早的奶", Group.PREP),
    NIGHT("night", "夜奶", Group.FEED, false),
    MILK("milk", "临时喝奶", Group.FEED, false),
    DIAPER("diaper", "换尿布", Group.CARE, false),
    POO("poo", "便便", Group.CARE, false),
    ASLEEP("asleep", "睡着了", Group.SLEEP, false),
    AWAKE("awake", "睡醒了", Group.SLEEP, false),
    BATH("bath", "洗澡", Group.CARE, false),
    SWIM("swim", "游泳", Group.CARE, false),
    HAND("handoff", "接手照看", Group.CARE, false),
    NOTE("note", "随手记", Group.NOTE, false),
    VISIT("visit", "预约", Group.VISIT, false),
    PLAN("plan", "作息设置", Group.PREP, false);

    val milk get() = group == Group.FEED && this != MEAL
    val sleep get() = group == Group.SLEEP && this != AWAKE
    val supplement get() = this == CHECK_A || this == CHECK_B
    fun key(day: LocalDate): String = if (this == PLAN) "family-plan" else if (scheduled) "$day.$code" else uid()
    companion object {
        fun read(value: String) = entries.first { it.code == value }
    }
}

const val DONE = "done"
const val SKIP = "skip"
const val PLANNED = "planned"
const val USED = "已按医嘱使用"
const val UNUSED = "已确认不用"
const val POO_CHANGED = "已换尿布"
val handoffDurations = linkedMapOf("只记接手" to 0,"30 分钟" to 30,"1 小时" to 60,"1 个半小时" to 90,"2 小时" to 120)
const val NURSED = "亲喂"
val milkTypes = listOf("母乳瓶喂", "配方奶", NURSED, "混合喂养")

data class Entry(
    val day: LocalDate, val kind: Kind, val minute: Int, val by: Role,
    val id: String = kind.key(day), val state: String = DONE,
    val amount: Int = 0, val note: String = "", val detail: String = "",
    val deleted: Boolean = false, val rev: Long = 0
) {
    // Erasing an entry from the visible ledger leaves only a minimal sync marker.
    fun redacted() = if (!deleted) this else copy(minute=0,amount=0,state=DONE,note="",detail="")
    fun sameContent(other: Entry): Boolean {
        if (id!=other.id || kind!=other.kind) return false
        if (deleted || other.deleted) return deleted && other.deleted
        return copy(rev=0, by=if(kind==Kind.HAND) by else other.by)==other.copy(rev=0)
    }
    fun relativeClock(on: LocalDate): String = when(day) {
        on -> clock(minute)
        on.minusDays(1) -> "昨天 "+clock(minute)
        else -> "${day.monthValue} 月 ${day.dayOfMonth} 日 "+clock(minute)
    }
    val done get() = !deleted && state == DONE
    val diaper get() = done && (kind == Kind.DIAPER || kind == Kind.WAKE ||
        kind == Kind.BEDPREP || (kind == Kind.POO && detail == POO_CHANGED))
    val title get() = if (kind == Kind.VISIT) note else kind.title
    val meetAt get() = if(kind==Kind.HAND && done) handoffDurations[detail]?.takeIf { it>0 }?.plus(minute) else null
    val handLine get() = clock(minute)+"  "+by.label+"已接手"+(meetAt?.let { " · "+clock(it)+" 碰头" } ?: "")
    val summary get() = listOfNotNull(
        if (state == SKIP) "今天跳过" else if (state == PLANNED) "已预约" else null,
        if (amount > 0) "$amount 毫升" else null,
        detail.ifBlank { null }, if (kind != Kind.VISIT) note.ifBlank { null } else null
    ).joinToString(" · ")
    fun json(): JSONObject = if(deleted && (minute!=0 || state!=DONE || note.isNotEmpty() || detail.isNotEmpty() || amount!=0))
        redacted().json() else JSONObject()
        .put("id", id).put("day", day.toString()).put("kind", kind.code).put("minute", minute)
        .put("by", by.code).put("state", state).put("amount", amount).put("note", note)
        .put("detail", detail).put("deleted", deleted).put("rev", rev)
    companion object {
        fun read(j: JSONObject) = Entry(
            LocalDate.parse(j.getString("day")), Kind.read(j.getString("kind")), j.getInt("minute"),
            requireNotNull(Role.from(j.getString("by"))), j.getString("id"), j.getString("state"),
            j.getInt("amount"), j.getString("note"), j.getString("detail"), j.getBoolean("deleted"), j.getLong("rev")
        ).redacted()
    }
}

data class Plan(
    val morning: Int = 480, val interval: Int = 210, val prep: Int = 30,
    val road: Int = 15, val bedtimeMilk: Int = 1200, val lead: Int = 10
) {
    fun encode() = listOf(morning, interval, prep, road, bedtimeMilk, lead).joinToString(",")
    companion object {
        fun decode(raw: String?): Plan {
            val v = raw?.split(',')?.map { it.toIntOrNull() ?: return Plan() } ?: return Plan()
            if (v.size != 6 || v[0] !in 450..570 || v[1] !in 180..270 ||
                v[2] !in 20..90 || v[3] !in 10..45 || v[4] !in 1170..1290 || v[5] !in 5..30) return Plan()
            return Plan(v[0], v[1], v[2], v[3], v[4], v[5])
        }
    }
}

// Stable ordering across phones. A tie never establishes who is physically holding the baby.
val chronological = compareBy<Entry>({it.day},{it.minute},{it.rev},{it.id})

// Times have minute precision. An explicit wake in the same minute closes the
// sleep, even when the two devices received revisions in the opposite order.
internal val sleepOrder=compareBy<Entry>({it.day},{it.minute},{!it.kind.sleep},{it.rev},{it.id})

data class DayStats(val entries: List<Entry>, val previous: List<Entry> = emptyList(), val following:List<Entry> = emptyList()) {
    val completed = entries.filter { it.done && it.kind != Kind.PLAN }.sortedWith(chronological)
    private val before = previous.filter { it.done && it.kind != Kind.PLAN }.sortedWith(chronological)
    val bottles = completed.filter { it.kind.milk }
    // A scheduled entry and a flexible entry can describe the same bottle even though
    // their IDs differ. This is a prompt to ask, never a medical rule or a merge.
    val nearFeeds:List<FeedPair> by lazy {
        val milk=before.filter {it.kind.milk && it.minute>=1425}+bottles
        buildList {
            for(i in milk.indices) {
                val second=milk[i]
                if(second !in bottles) continue
                for(j in i-1 downTo 0) {
                    val first=milk[j]
                    if(second.day.at(second.minute)-first.day.at(first.minute)>15*60000L) break
                    if(first.id==second.id || first.kind.scheduled && second.kind.scheduled) continue
                    if(first.amount>0 && second.amount>0 && kotlin.math.abs(first.amount-second.amount)>15) continue
                    add(FeedPair(first,second))
                }
            }
        }
    }
    val ml = bottles.sumOf { it.amount }
    val diapers = completed.count { it.diaper }
    val stools = completed.count { it.kind == Kind.POO }
    val lastBottle = bottles.lastOrNull() ?: before.lastOrNull {it.kind.milk}
    val lastDiaper = completed.lastOrNull { it.diaper } ?: before.lastOrNull {it.diaper}
    fun recentBottle(minute: Int, except: String?) =
        bottles.lastOrNull { it.id!=except && it.minute<=minute } ?:
            before.lastOrNull { it.kind.milk && it.id!=except }

    private val exchanges=completed.filter { it.kind==Kind.HAND }
    private val latest=exchanges.takeLastWhile { it.minute==exchanges.last().minute }
    val ambiguousHands = latest.takeIf { g->g.map{it.by}.distinct().size>1 }.orEmpty()
    val handoff = latest.lastOrNull()?.takeIf { ambiguousHands.isEmpty() }
    // While two people disagree, preserve both their meetings and the previous agreed meeting.
    val meetings = if (ambiguousHands.isEmpty()) listOfNotNull(handoff) else {
        val earlier=exchanges.dropLast(latest.size)
        (listOfNotNull(earlier.lastOrNull())+ambiguousHands)
            .filter { it.meetAt!=null }.distinctBy { it.meetAt }
    }

    private fun sleepEvent(e:Entry) = e.kind.group == Group.SLEEP || e.kind == Kind.WAKE
    private val sleepEvents=completed.filter(::sleepEvent).sortedWith(sleepOrder)
    private val previousSleep=before.filter(::sleepEvent).maxWithOrNull(sleepOrder)
    private val overnight = previousSleep?.takeIf { it.kind.sleep }
    val lastSleepChange = sleepEvents.lastOrNull() ?: previousSleep
    private val openSleep=lastSleepChange?.takeIf { it.kind.sleep }
    val nextWake=if(openSleep!=null && openSleep in completed) following.asSequence()
        .filter{ it.done && sleepEvent(it) }.minWithOrNull(sleepOrder)?.takeUnless{it.kind.sleep} else null
    val asleepSince = openSleep?.takeIf {nextWake==null}
    val bathCount = completed.count { it.kind == Kind.BATH || it.kind == Kind.SWIM }
    val naps = completed.count { it.kind.sleep && it.kind != Kind.BED }
    // Daily totals contain today's portion only. Show the entire overnight spell separately.
    val overnightEnd = sleepEvents.firstOrNull()?.takeIf { !it.kind.sleep && overnight!=null }
    val overnightMinutes = overnightEnd?.let { 1440-overnight!!.minute+it.minute }
    val sleepMinutes: Int get() {
        var start: Int? = if (overnight!=null) 0 else null
        var total = 0
        for (e in sleepEvents) {
            if (e.kind.sleep) start = e.minute
            if (e.kind == Kind.AWAKE || e.kind == Kind.WAKE) {
                start?.let { total += e.minute - it }
                start = null
            }
        }
        if(nextWake!=null && start!=null) total+=1440-start
        return total
    }
}

data class FeedPair(val first:Entry,val second:Entry) {
    val key:String by lazy {
        val ids=listOf(first,second).sortedBy{it.id}.joinToString("|"){it.id+"@"+it.day.at(it.minute)+"/"+it.amount+"/"+it.by.code}
        java.util.Base64.getUrlEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(ids.toByteArray()))
    }
}

fun validVisitTime(planned: Boolean, instant: Long, at: Long) = if(planned) instant>at else instant<=at
