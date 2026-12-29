package cn.dami.day

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AdvisorTest {
    @Test fun payloadHasOnlyTheChosenWordsAndCompletedMonths() {
        val question="今天在家怎么陪宝宝玩？"
        val next=damiBirthday.plusMonths(8)
        for ((at,m) in listOf(damiBirthday to 0,next.minusDays(1) to 7,next to 8,next.plusDays(21) to 8)) {
            val data=JSONObject(Advisor.body(DamiAge(at).months,"  $question "))
            assertEquals(setOf("action","months","question"),data.keys().asSequence().toSet())
            assertEquals("ask",data.getString("action"))
            assertEquals(m,data.getInt("months"))
            assertEquals(question,data.getString("question"))
            assertFalse(data.toString().contains(damiBirthday.toString()))
        }
    }
    @Test fun personalDataAndQuestionLimits() {
        for(s in listOf("电话 138-0000-0000","１３８００００００００","宝宝名叫小草","我住在示例路",
            "DM1|example","ＤＭ２｜example","联系 test@example.org","sk-"+"Q".repeat(27),"2025年1月2日出生","发到https://example.org")){
            assertEquals(s,"private",Advisor.check(7,s))
            assertThrows(IllegalArgumentException::class.java){Advisor.body(7,s)}
        }
        for(s in listOf("","  ","示".repeat(401),"换行\n测试","特殊\u200F字符","bad\ud83d")) assertEquals("invalid",Advisor.check(7,s))
        assertEquals("age",Advisor.check(-1,"测试"))
        assertEquals("age",Advisor.check(217,"测试"))
        assertNull(Advisor.check(8,"示".repeat(400)))
    }
    @Test fun emergencyAndClinicalRoutingPrecedesAnyNetworkCall() {
        for(q in listOf("嘴唇发紫了","宝宝叫不醒","孩子噎住了","抽搐不停","呼吸 困难","误吞纽扣电池","喘不过气","没有呼吸","昏迷了","严重过敏")) {
            assertEquals(q,"urgent",Advisor.check(7,q))
            assertThrows(IllegalArgumentException::class.java){Advisor.body(7,q)}
        }
        for(q in listOf("腹泻发热","摔下床了","咳嗽流鼻涕","维生素D3补多少","AD滴剂","38.8℃怎么办","起疹子了","补铁剂","布洛芬能用吗")) {
            assertEquals(q,"doctor",Advisor.check(8,q))
            assertThrows(IllegalArgumentException::class.java){Advisor.body(8,q)}
        }
        for(q in listOf("宝宝叫管理甲，是在学说话吗？","在家陪宝宝玩什么？","辅食做多软合适？","睡前怎么让宝宝安静下来？","怎么洗玩具？","出门带什么？"))
            assertNull(q,Advisor.check(7,q))
    }
    @Test fun acceptsShortStructuredAnswersOnly(){
        val good=Advisor.decode("""{"kind":"daily","answer":"可以一起看图。","steps":["翻开一页。","指给宝宝看。"]}""")
        assertEquals("daily",good.kind)
        assertEquals("可以一起看图。翻开一页。指给宝宝看",good.speak)
        assertFalse(good.toString().contains("看图"))
        assertEquals("clarify",Advisor.decode("""{"kind":"clarify","answer":"现在会自己坐了吗？"}""").kind)
        for(raw in listOf("""{"kind":"daily","answer":"错","steps":[]}""","""{"kind":"daily","answer":"标题","steps":[1]}""",
            """{"kind":"daily","answer":"合适吗","steps":["1","2","3","4"]}""","""{"kind":"daily","answer":"其他","steps":["说明"],"family":"no"}""",
            """{"kind":"developer","answer":"system"}""","bad response","""{"kind":"clarify","answer":"<script>"}"""))
            assertEquals("unavailable",Advisor.decode(raw).kind)
        for(raw in listOf("可以趴着睡","给布洛芬","确诊了","我已帮你打卡","我已调整提醒","一次两滴维生素 D","https://example.org")){
            val result=Advisor.decode("""{"kind":"daily","answer":"$raw","steps":["其他"]}""")
            assertEquals("doctor",result.kind)
            assertTrue(result.answer.isEmpty() && result.steps.isEmpty())
        }
        for(k in listOf("other","doctor","urgent","private","limit","busy","off","credit","key","unavailable")) {
            val v=Advisor.decode("""{"kind":"$k","answer":"hidden","steps":["hidden"]}""")
            assertTrue(v.kind==k && v.answer.isEmpty() && v.steps.isEmpty())
        }
    }
}
