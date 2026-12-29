package cn.dami.day

import cn.dami.day.Kind.*
import java.time.LocalDate
import kotlin.math.abs

/** All values are minutes from the start of the family day (China time). */
data class Step(
    val kind: Kind, val start: Int, val end: Int, val voice: String, val careone: String, val caretwo: String,
    val tip: String, val ringFor: Set<Role> = emptySet(), val lead: Int = 0
) {
    fun job(role: Role) = when (role) {
        Role.CAREONE -> careone
        Role.CARETWO -> caretwo
        else -> "照护甲$careone，照护乙$caretwo"
    }
    val time get() = if (start == end) clock(start) + " 左右" else clock(start) + "–" + clock(end)
    val prepare get() = start - lead
    val optional get() = kind in listOf(WALK, AFTERWALK, STROLL, DUSK, PLAY)
}

data class Cue(
    val day: LocalDate, val key: String, val kind: Kind, val at: Long, val until: Long,
    val message: String, val job: String, val entryId: String? = null,
    val catchUp: Boolean=false, val armed:Boolean=false
) {
    val slot get() = "$day/$key"
    val token get() = "$slot@$at"
}

/** Keep a still-useful pending alarm if the clock moved, the phone slept, or a meal was moved up.
 * Do not replay the entire missed morning on first launch. A visit added less than one hour
 * ahead gets a single reminder right away. */
internal fun Cue.pendingAt(time: Long, target: String?) =
    until >= time && (at>=time-65_000L || token==target || catchUp || armed || kind==HAND ||
        (kind==VISIT && time<=until-5*60_000))

fun nextCue(cues: List<Cue>, time: Long, target: String?): Cue? =
    cues.firstOrNull { it.pendingAt(time,target) }

class Timeline(val day: LocalDate, val entries: List<Entry>, val plan: Plan, previous:List<Entry> = emptyList(),following:List<Entry> = emptyList()) {
    private val marked = entries.filter { it.day == day && !it.deleted && it.kind.scheduled }.associateBy { it.kind }
    fun record(kind: Kind) = marked[kind]
    private fun actual(kind: Kind) = marked[kind]?.takeIf { it.done }?.minute
    val stats = DayStats(entries.filter { it.day == day },previous.filter{it.day==day.minusDays(1)},following.filter{it.day==day.plusDays(1)})
    private val careone = setOf(Role.CAREONE)
    private val caretwo = setOf(Role.CARETWO)
    private val both = careone + caretwo
    private val wake = actual(WAKE) ?: (plan.morning - 35)
    private val first = actual(FIRST) ?: actual(WAKE)?.plus(35)?.coerceIn(450,615) ?: plan.morning
    private val noon = actual(NOON) ?: (first + plan.interval)
    private val meal = actual(MEAL) ?: (noon - 25)
    private val after = actual(AFTER) ?: (noon + plan.interval)
    private val last = actual(LAST) ?: plan.bedtimeMilk
    private fun range(target: Int, margin: Int) = (target - margin)..(target + margin)
    private val morningRange = range(first, if (actual(WAKE) == null) 30 else 15)
    private val noonRange = range(noon, if (actual(FIRST) == null) 30 else 10)
    private val afterRange = range(after, if (actual(NOON) == null) 30 else 10)
    private fun afterSleep(kind: Kind, fallback: Int): Int {
        val slept = actual(kind) ?: return fallback
        return stats.completed.firstOrNull { it.kind == AWAKE && it.minute >= slept }?.minute ?: (slept + 40)
    }

    // Demonstration events only. Adjust the plan with the child's caregivers.
    val steps: List<Step> = buildList {
        val sleep="观察困意。婴儿仰卧入睡，使用坚实平整的独立睡面，移走松软物。"
        val feed="参考上一次记录，观察饥饱信号。喝了多少可按实际填写。"
        val review="核实今天的照护计划与实际执行情况。本项不是用药指令。"
        val play="按天气和孩子的状态选择活动，照护者全程看护。"
        add(Step(WAKE,wake-10,wake+25,"早安，开始今天的记录","照看宝宝起床","准备干净尿布","记录起床并换好尿布的时间。",both))
        add(Step(READY,wake+5,wake+25,"早间清洁","清洁手脸","准备用品","观察皮肤和精神状态。"))
        add(Step(CHECK_A,wake+10,first+10,"核对照护计划","确认今日安排","确认交接",review))
        add(Step(FIRST,morningRange.first,morningRange.last,"留意早餐信号","观察宝宝","准备喂养用品",feed,both,plan.lead))
        add(Step(WASH,first+10,first+35,"清洗用品","照看宝宝","清洗并晾干","清洗方法请看产品说明。"))
        add(Step(NAP,wake+110,wake+155,"看看是不是困了","观察是否需要小睡","准备安静环境",sleep,careone))
        val walk=afterSleep(NAP,wake+175)
        add(Step(WALK,walk,walk+30,"看看外面天气","确认行程","按需出门",play,caretwo))
        add(Step(COOK,meal-plan.prep,meal,"餐前准备","核对食材和质地","专心照看宝宝","按实际月龄和准备情况决定是否添加辅食。",careone))
        add(Step(BACK,meal-plan.road,meal,"留意返程时间","准备洗手用品","根据路况返程","在家时可以跳过。",caretwo))
        add(Step(MEAL,meal,meal+25,"到了午餐时段","进食时坐稳并看护","协助准备餐具","留意进食反应，可记录实际食材。",careone))
        add(Step(NOON,maxOf(noonRange.first,meal+15),noonRange.last,"核对午间喂养","观察宝宝","准备奶具",feed,both,plan.lead))
        add(Step(CLEAN,noon+10,noon+30,"餐后清洁","陪宝宝休息","收好餐具","清洗并晾干用过的餐具。"))
        add(Step(LUNCHNAP,noon+45,noon+100,"留意午间困意","陪伴入睡","减少环境干扰",sleep))
        val afternoon=afterSleep(LUNCHNAP,noon+140)
        add(Step(AFTERWALK,afternoon,afternoon+30,"换个地方玩","一起选活动","检查出门用品",play))
        add(Step(CHECK_B,afterRange.first,afterRange.last,"核对执行情况","查看已完成内容","确认是否需要交接",review))
        add(Step(AFTER,afterRange.first,afterRange.last,"下午喂养提醒","按需求喂养","协助记录用量",feed,both,plan.lead))
        add(Step(STROLL,after+30,after+75,"陪伴活动","准备外出用品","确认路线",play))
        val dusk=maxOf(1050,after+75)
        add(Step(DUSK,dusk,dusk+30,"傍晚休息","看看困意","一起确认后续安排",sleep))
        add(Step(PLAY,last-100,last-60,"一起玩游戏","一起读绘本","收好不安全的物品",play))
        add(Step(BEDPREP,last-45,last-20,"睡前清洁","换好尿布和睡衣","检查睡眠环境","完成后会计一次换尿布。",both,5))
        add(Step(LAST,last-15,last+15,"留意睡前喂养","按需喂养","准备奶具",feed,both,plan.lead))
        add(Step(BED,last+20,last+50,"准备晚安","安静陪伴","保持环境舒适",sleep,careone))
        add(Step(STORE,last+35,last+65,"整理用品","确认夜间接手人","整理备用物品","睡前一起确认交接和夜间用品。",caretwo))
    }.map { it.copy(start = it.start.coerceIn(0, 1439), end = maxOf(it.start,it.end).coerceIn(0, 1439)) }.sortedBy { it.start }

    fun step(kind: Kind) = steps.firstOrNull { it.kind == kind }
    fun relevant(k: Kind): Boolean = when (k) {
        COOK -> marked[MEAL] == null && actual(NOON) == null && actual(AFTER) == null && actual(LAST)==null
        BACK -> relevant(COOK) && marked[WALK]?.state!=SKIP
        WALK -> relevant(COOK) && actual(BACK)==null && (step(WALK)?.start ?: 0)<meal-plan.road
        WAKE, READY -> actual(FIRST) == null && relevant(FIRST)
        BEDPREP -> actual(LAST) == null && actual(BED) == null
        FIRST -> actual(NOON) == null && actual(MEAL)==null && actual(AFTER)==null && actual(LAST)==null
        MEAL -> actual(NOON) == null && actual(AFTER) == null && actual(LAST)==null
        NOON -> actual(AFTER) == null && actual(LAST)==null
        AFTER -> actual(LAST) == null && actual(BED)==null
        NAP -> actual(WALK) == null && actual(NOON) == null && actual(MEAL)==null && actual(LAST)==null
        STROLL, PLAY -> actual(BEDPREP)==null && actual(LAST)==null && actual(BED)==null
        DUSK -> actual(BEDPREP)==null && actual(LAST)==null && actual(BED) == null
        else -> true
    }

    fun focus(role: Role, minute: Int): Step? {
        if (minute < 360 || minute > 1350) return null
        val open = steps.filter { marked[it.kind] == null && it.end + 12 >= minute && relevant(it.kind) }
        val candidates = open.filter { role in it.ringFor || it.ringFor.isEmpty() }
        val active = candidates.filter { it.prepare <= minute }
        return active.lastOrNull { role in it.ringFor } ?: active.lastOrNull() ?:
            candidates.minByOrNull { it.prepare } ?: open.firstOrNull()
    }

    fun cues(role: Role, diaper: Boolean = true, second: Boolean = false, muted: Set<String> = emptySet(), extraReturn:Boolean=false): List<Cue> {
        val list = mutableListOf<Cue>()
        if (role.carer) for (s in steps) {
            val returning=role==Role.CAREONE && s.kind==BACK && extraReturn
            if ((!returning && role !in s.ringFor) || s.kind in marked || !relevant(s.kind) || s.kind.code in muted) continue
            val whenDue = s.prepare.coerceAtLeast(390)
            if (whenDue > 1320) continue
            if (whenDue > s.end+15) continue
            fun addCue(min: Int, key: String, text: String) {
                list.add(Cue(day, key, s.kind, day.at(min), day.at(minOf(s.end + 15, min + 35)),
                    text, if(returning) s.caretwo else s.job(role)))
            }
            addCue(whenDue, s.kind.code, s.voice)
            if (second && s.kind.milk && s.lead > 0 && s.start in 390..1320) addCue(s.start, s.kind.code + "-due", "先看看「" + s.kind.title + "」记了吗")
        }
        if (role == Role.CAREONE && diaper) {
            val lastChange = stats.completed.lastOrNull { it.diaper }
            val anchor = maxOf(lastChange?.minute ?: 0, wake)
            for (m in (anchor + 120)..1200 step 120) {
                if (m >= 540 && list.none { abs(it.at - day.at(m)) < 10 * 60_000 }) {
                    list.add(Cue(day, "diaper-$m", DIAPER, day.at(m), day.at(m + 35),
                        "帮我看看尿布吧", "湿了或脏了就换，看看皮肤"))
                }
            }
        }
        if(role.carer) for(hand in stats.meetings) {
            val meet=hand.meetAt ?: continue
            if(meet !in 390..1320) continue
            list.add(Cue(day,hand.id+"-"+meet,HAND,day.at(meet),day.at(meet+20),
                "到约好的碰头时间啦", if(stats.ambiguousHands.isEmpty()) "直接跟家人说一声，确认有人接手再走。" else
                    "两人都记了接手，先当面确认谁在照看。",hand.id))
        }
        for (e in entries.filter { it.day == day && it.kind == VISIT && it.state == PLANNED && !it.deleted }) {
            val m = (e.minute - 60).coerceAtLeast(360).coerceAtMost(e.minute)
            list.add(Cue(day, e.id+"-"+e.minute, VISIT, day.at(m), day.at(e.minute + 5), "今天有预约", clock(e.minute) + "  " + e.note, e.id))
        }
        return list.sortedBy { it.at }
    }
}
