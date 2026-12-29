package cn.dami.day

import java.time.LocalDate
import java.time.Period

/** All dates come from the existing Shanghai family calendar. No birthday in the sync payload. */
val damiBirthday: LocalDate = LocalDate.parse(BuildConfig.SAMPLE_BIRTHDAY)
fun shortDate(day:LocalDate) = day.monthValue.toString()+"月"+day.dayOfMonth+"日"

enum class AgeBand(val since:Int,val label:String) {
    CLOCK(-1,"核对日期"), EARLY(0,"未满 6 个月"), START(6,"6～7 个月"),
    EIGHT(8,"满 8 个月"), MOVE(9,"9～11 个月"), YEAR(12,"12～17 个月"),
    TODDLER(18,"18～23 个月"), LATER(24,"已满 2 岁");

    val inGuide get() = since in 6..23
    val firstDay get() = damiBirthday.plusMonths(since.coerceAtLeast(0).toLong())
    val next get() = entries.getOrNull(ordinal+1)

    // The same Chinese standard throughout. The preview cannot schedule meals or alter the profile.
    val rhythm get() = when(this) {
        START,EIGHT -> "满 6～8 个月可逐步适应辅食并继续喂奶。具体安排请与儿保医生讨论。"
        MOVE -> "9～11 个月可参考每天 2～3 餐辅食、1～2 次加餐，继续喂奶。由家长和儿保结合食量与生长确定。"
        YEAR,TODDLER -> "满一岁后，向家人三餐靠拢，参考每天 3 餐、2 次加餐，可继续母乳喂养。按饥饱调整。"
        CLOCK -> "手机日期早于小芽的生日。请先核对系统日期和时间。"
        EARLY -> "先按儿保意见喂奶。约满 6 个月再结合发育情况评估辅食准备。"
        LATER -> "这本辅食参考覆盖满 6 个月到未满 2 岁。请和家人重新核对饮食与作息。"
    }
    val focus get() = when(this) {
        START -> "先看能否坐稳、稳住头，愿意张嘴并能吞下食物。吃顺了再让泥糊稍稠一点。"
        EIGHT -> "从吃惯的泥糊试起，观察能否处理细软小颗粒。八个月不用突然停米粉、改成喝粥。"
        MOVE -> "愿意咀嚼时试细碎软食，练习自己拿勺和用杯。吃得慢，给小芽一点时间。"
        YEAR -> "从家人饭菜里先分一小份，再给大人调味。让小芽自己舀，大人守在身边。"
        TODDLER -> "练习用勺、用杯。大人提供多样的软食，让小芽自己决定吃多少。"
        else -> rhythm
    }
    val texture get() = when(this) {
        START -> "把熟食压成细腻稠泥，用舌头能压碎。吃顺了再试少量细软碎末。"
        EIGHT -> "从吃惯的稠泥开始。吞咽顺畅再留少量细软碎末，仍要软到舌头能压碎。"
        MOVE -> "按咀嚼能力剁碎、煮软，能用牙床压碎。不要整块肉、圆丸或硬粒。"
        YEAR,TODDLER -> "做成软烂的小份家常饭，肉菜切碎、去骨去刺，硬的压烂。仍要防噎。"
        else -> rhythm
    }
    val play get() = when(this) {
        START -> "醒着时在地垫上面对面玩。把放不进嘴的大玩具放在伸手能摸到的地方，等小芽去够，模仿他的声音。"
        EIGHT -> "大人用双手遮住自己的脸，再露出来说「小芽，我在呢」。等他笑或出声再来一次。"
        MOVE -> "把大玩具藏到身后，问「去哪儿了」，再让小芽找。要离开时说一声，让接手的人先陪他玩。"
        YEAR -> "示范把大积木放进宽口盒再取出。和小芽轮流玩，看图说名字，出门挥挥手。"
        TODDLER -> "在清空障碍的地面轻轻滚球。轮流指绘本里的小动物，学它们叫，给小芽时间回应。"
        else -> "跟着孩子的兴趣面对面说话，儿保时聊聊最近的新本领。"
    }
    val bath get() = when(this) {
        START,EIGHT -> "会翻身也要扶稳头颈和身体。不想下水就先擦洗脸、脖子、手和屁屁。"
        MOVE -> "会坐、会爬也会滑倒。毛巾提前放到伸手可拿处，不靠浴椅看娃。"
        YEAR,TODDLER -> "会扶站、会走后更要防滑和突然跨进水里。洗完立刻倒空盆桶，关好浴室门。"
        else -> "始终有大人在伸手就能扶到的地方照看。"
    }
    val diaper get() = when(this) {
        START,EIGHT -> "翻身很快，先把用品放到手边，在地垫上换。"
        MOVE -> "越会爬越要在地面换。可以让另一位大人递个大玩具陪他，拉拉裤按合身和好换选。"
        YEAR,TODDLER -> "一边换一边说「湿了，换干净的」。让小芽递一片干净尿裤，仍要及时检查和更换。"
        else -> "脏湿及时处理。"
    }
}

data class DamiAge(val day:LocalDate) {
    private val period = if(day<damiBirthday) null else Period.between(damiBirthday,day)
    val months:Int = period?.toTotalMonths()?.toInt() ?: -1
    val days:Int = period?.days ?: 0
    val band:AgeBand = AgeBand.entries.last { it.since<=months }
    val label:String get() = when {
        months<0 -> "请核对手机日期"
        months==0 && days==0 -> "出生当天"
        months==0 -> "$days 天"
        else -> "$months 个月"+if(days==0) "整" else " $days 天"
    }
    val upcoming:String get() {
        if(months<0)return band.rhythm
        val n=listOf(6,8,9,12,18,24).firstOrNull { it>months } ?: return "满两岁后请和儿保重新看安排"
        val next=damiBirthday.plusMonths(n.toLong())
        val d=if(day.year!=next.year) next.year.toString()+"年"+shortDate(next) else shortDate(next)
        return d+"满 "+n+" 个月"
    }
}
