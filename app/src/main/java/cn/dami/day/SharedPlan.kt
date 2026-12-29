package cn.dami.day

import java.time.LocalDate

/**
 * Windows already synchronises one family-plan object. Its clock and food list are
 * independent fields. The common base stays on this phone, never in the plain note or
 * request. No base (old pending edits, restores, imports) means explicit review.
 */
internal fun defaultPlan(who:Role) =
    Entry(LocalDate.of(2000,1,1),Kind.PLAN,0,who,detail=Plan().encode())

internal fun Entry.canCombinePlan():Boolean = kind==Kind.PLAN && id=="family-plan" &&
    !deleted && state==DONE && detail==Plan.decode(detail).encode() && Pantry.decode(note)!=null

internal fun combineIndependentPlanEdits(base:Entry,local:Entry,remote:Entry):Entry? {
    if(!base.canCombinePlan() || !local.canCombinePlan() || !remote.canCombinePlan())return null
    // Pre-1.2 writers may unknowingly erase the whole list. Explicit clearing in
    // 1.2+ uses foods1||. Never infer permission to clear from a missing note.
    if(base.note.isNotEmpty() && (local.note.isEmpty() || remote.note.isEmpty()))return null
    fun pick(before:String,mine:String,theirs:String):String?=when {
        mine==theirs || mine==before -> theirs
        theirs==before -> mine
        else -> null
    }
    val clock=pick(base.detail,local.detail,remote.detail) ?: return null
    val foods=pick(base.note,local.note,remote.note) ?: return null
    return remote.copy(detail=clock,note=foods,by=local.by)
}

/** Never reinstate a paused food by picking a side in a conflict. Reintroduction
 * requires removing the pause and confirming the ingredient in the normal editor. */
internal fun reviewedPantry(mine:Pantry,family:Pantry,keepMine:Boolean):Pantry {
    val blocked=mine.pause+family.pause
    val chosen=if(keepMine)mine else family
    return Pantry(chosen.familiar-blocked,blocked)
}

internal fun Row.protectEarlierPauses():Entry {
    // Missing metadata on a legacy clock edit cannot lift an earlier restriction.
    if(!entry.canCombinePlan())return entry
    val mine=requireNotNull(Pantry.decode(entry.note))
    val blocked=(conflict ?: planBase)?.let { Pantry.decode(it.note)?.pause }.orEmpty()
    if(blocked.all { it in mine.pause })return entry
    val kept=Pantry(mine.familiar-blocked,mine.pause+blocked)
    return entry.copy(note=kept.encode())
}

internal fun Row.canChooseParts()=entry.canCombinePlan() && conflict?.canCombinePlan()==true

internal fun Row.reviewPlan(mineClock:Boolean,mineFoods:Boolean,who:Role):Entry {
    require(who.planner && canChooseParts())
    val family=requireNotNull(conflict)
    val list=reviewedPantry(requireNotNull(Pantry.decode(entry.note)),requireNotNull(Pantry.decode(family.note)),mineFoods)
    val encoded=if(list.empty && entry.note.isBlank() && family.note.isBlank()) "" else list.encode()
    return family.copy(by=who,detail=if(mineClock)entry.detail else family.detail,note=encoded)
}

internal fun Row.foodDispute():Boolean = conflict!=null &&
    (entry.kind==Kind.MEAL || conflict.kind==Kind.MEAL || entry.extraFood || conflict.extraFood)

internal fun latestSleepIn(entries:List<Entry>)=entries.asSequence()
    .filter { it.done && (it.kind.group==Group.SLEEP || it.kind==Kind.WAKE) }
    .maxWithOrNull(sleepOrder)
