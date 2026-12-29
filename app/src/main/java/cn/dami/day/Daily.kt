package cn.dami.day

/** One matching rule shared by the main shortcut and the full menu.
 * Only suggest an outstanding feeding. The form shows its name before saving. */
internal fun Timeline.bottleAt(minute:Int):Kind? =
    steps.filter { it.kind.milk && record(it.kind)==null && relevant(it.kind) &&
        minute in (it.start-60)..(it.end+80) }
        .minByOrNull { kotlin.math.abs(it.start-minute) }?.kind

internal fun Timeline.quickMilk(minute:Int):Kind {
    // The full menu suggests nearby slots. Be more conservative on the fast path:
    // an early extra bottle must not silently mark a future bottle or cancel lunch.
    val slot=bottleAt(minute)?.let { step(it) }
    if(slot!=null && minute in slot.prepare..(slot.end+15) &&
        (slot.kind!=Kind.NOON || record(Kind.MEAL)!=null || minute>=slot.start)) return slot.kind
    return if(minute !in 360..1350) Kind.NIGHT else Kind.MILK
}

internal fun Timeline.quickSleep(minute:Int):Kind {
    if(stats.asleepSince!=null) return Kind.AWAKE
    return steps.filter { it.kind.sleep && record(it.kind)==null && relevant(it.kind) &&
        minute in (it.start-45)..(it.end+45) }
        .minByOrNull { kotlin.math.abs(it.start-minute) }?.kind ?: Kind.ASLEEP
}

internal data class QuickItem(val label:String,val kind:Kind,val recent:String)

internal fun Timeline.quickItems(minute:Int):List<QuickItem> {
    val sleep=quickSleep(minute)
    val transition=stats.lastSleepChange
    fun previous(entry:Entry?)=entry?.let { "上次 "+it.relativeClock(day) }.orEmpty()
    val bottle=stats.lastBottle
    return listOf(
        QuickItem("喝奶",quickMilk(minute),previous(bottle)),
        QuickItem("换尿布",Kind.DIAPER,previous(stats.lastDiaper)),
        QuickItem("便便",Kind.POO,previous(stats.completed.lastOrNull { it.kind==Kind.POO })),
        QuickItem(if(sleep==Kind.AWAKE) "睡醒了" else "睡着了",sleep,
            if(transition==null) "" else transition.relativeClock(day)+if(transition.kind.sleep) " 入睡" else " 醒来")
    )
}

/** A spoken digest contains no free-form notes. Count only logged events. */
internal fun Timeline.readToday(who:Role,uncertain:Boolean):String {
    val text=mutableListOf(who.label+"，这是小芽今天的记录")
    if(uncertain)text+="记录可能不全，请先和家人核对"
    val s=stats
    if(s.completed.isEmpty()) text+="今天还没有记下事情"
    if(s.bottles.isNotEmpty()){
        val last=s.bottles.last()
        text+="喝奶记了 "+s.bottles.size+" 次，最近一次是 "+spokenTime(last.minute)+
            if(last.amount>0) "，喝了 "+last.amount+" 毫升" else ""
    }
    if(s.diapers>0) text+="换尿布记了 "+s.diapers+" 次，最近一次是 "+spokenTime(s.lastDiaper!!.minute)
    if(s.stools>0) text+="便便记了 "+s.stools+" 次"
    s.lastSleepChange?.takeIf { it.day==day }?.let {
        text+=spokenTime(it.minute)+if(it.kind.sleep) " 记了入睡，还没记睡醒" else " 记了睡醒"
    }
    if(s.completed.isNotEmpty() && s.bottles.isEmpty() && s.diapers==0 && s.stools==0 &&
        s.lastSleepChange?.day!=day)text+="今天记下了 "+s.completed.size+" 件事"
    return text.joinToString("。",postfix="。")
}

private fun spokenTime(minute:Int)=(minute/60).toString()+" 点"+if(minute%60==0) "整" else " "+minute%60+" 分"
