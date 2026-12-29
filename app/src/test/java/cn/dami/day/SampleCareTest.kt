package cn.dami.day

import org.junit.Assert.*
import org.junit.Test

class SampleCareTest {
    private val day=damiBirthday.plusMonths(9)
    private val plan=Plan()
    private fun line(vararg entries:Entry) = Timeline(day,entries.toList(),plan)

    @Test fun twoCarersDoNotGetTheSamePreparingTask() {
        val timeline=line()
        val first=timeline.cues(Role.CAREONE)
        val second=timeline.cues(Role.CARETWO)
        assertTrue(first.any { it.kind==Kind.COOK })
        assertTrue(first.none { it.kind==Kind.BACK })
        assertTrue(second.any { it.kind==Kind.BACK })
        assertTrue(second.none { it.kind==Kind.COOK })
        assertTrue(timeline.cues(Role.VIEWER).isEmpty())
        assertTrue(timeline.cues(Role.OWNERONE).isEmpty())
        assertTrue(timeline.cues(Role.OWNERTWO).isEmpty())
        for(c in first+second) assertTrue(c.at<c.until)
    }

    @Test fun actualBreakfastShiftsLaterRemindersAndCompletedWorkIsNotRepeated() {
        fun back(t:Timeline)=t.cues(Role.CARETWO).single{it.kind==Kind.BACK}.at
        val milk=Entry(day,Kind.FIRST,plan.morning+15,Role.CAREONE)
        assertEquals(15*60_000L,back(line(milk))-back(line()))
        val meal=Entry(day,Kind.MEAL,plan.morning+plan.interval,Role.CAREONE)
        assertTrue(line(milk,meal).cues(Role.CARETWO).none{ it.kind==Kind.BACK })
    }

    @Test fun accessAndExampleDatesStaySeparateFromTheNotebook() {
        assertEquals(5,Role.entries.map{it.code}.distinct().size)
        for(role in Role.entries) {
            assertEquals(role,Role.from(role.code))
            assertEquals(role.carer,role.canEdit("note"))
            assertEquals(role!=Role.VIEWER,role.canEdit("visit"))
            assertEquals(role!=Role.VIEWER,role.canEdit("plan"))
        }
        val question="在家陪宝宝玩什么？"
        val body=Advisor.body(DamiAge(day).months,question)
        assertFalse(body.contains(damiBirthday.toString()))
        assertFalse(Role.entries.any{body.contains(it.label)})
        assertEquals(9,DamiAge(day).months)
    }
}
