package cn.dami.day

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import javax.net.ssl.HttpsURLConnection

/** Single turn, in memory only. The network client never receives a Snapshot or a Ledger. */
internal class TeacherReply(val kind:String, val answer:String="", val steps:List<String> = emptyList()) {
    val speak get()= (listOf(answer)+steps).joinToString("。") { it.trimEnd('。') }
}

internal object Advisor {
    const val media = "application/vnd.dami.coach.v1+json"
    const val limit = 400
    // The Windows worker independently enforces the same rules. Keep in sync with advisor.go.
    private val urgentText = Regex("""呼吸困难|喘不过来|喘不上来|呼吸急促|呼吸不正常|呼吸微弱|没气了|呼吸费力|无法呼吸|呼吸不(畅|过来)|不能呼吸|没(有)?呼吸|不呼吸|呼吸(暂停|停止)|窒息|喘不(动|过气|上气)|口唇.{0,3}(青|紫)|嘴(唇|巴).{0,3}(青|紫)|脸(色)?.{0,3}(青|紫)|发绀|叫不醒|唤不醒|突然没反应|失去反应|没有意识|不省人事|失去意识|意识不清|没有反应|昏迷|抽搐|抽风|惊厥|噎(住|着|到了)|呛住|异物卡|卡(住)?(了)?喉|呛(得|到).{0,6}(不出|没气)|咳不出声|哭不出声|吞(下|了)?.{0,4}(电池|磁铁)|误(吞|服|食)|溺水|中毒|过量|吐血|大出血|严重过敏|喉(咙|头).{0,3}肿|choking|notbreathing|can['’]?tbreathe|unconscious|unresponsive|seizure""")
    private val secretText = Regex("""(?i)(dm[12][|｜]|dami[.]|家庭码|验证码|密钥|手机号|身份证|微信号|我的电话|我(名)?叫|住(在|址)|家在|家庭地址|宝宝名叫|宝宝(的)?名字(是|叫)|[0-9]{3}[-.()]{0,2}[0-9]{4}[-.()]{0,2}[0-9]{4}|[0-9]{4}[-./年][0-9]{1,2}[-./月][0-9]{1,2}|sk-[a-z0-9_-]{8,}|bearer[a-z0-9_-]{12,}|https?://|[0-9]{11}|[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,})""")
    private val clinicianText = Regex("""药品|止咳|几滴|几片药|药吃|奶粉比例|退烧|退热|发烧|发热|高烧|高热|体温|腹泻|拉肚子|便血|血便|呕吐|喷射.{0,3}吐|起疹|皮疹|荨麻疹|全身红|过敏反应|起红(斑|疹|点)|过敏了|脱水|不排尿|没有尿|没尿|一直不喝奶|拒奶|异常嗜睡|精神萎靡|黄疸|摔(了|伤|下|到|床)|坠床|磕(头|到)|撞(头|到)|跌(落|倒)|烫伤|流血|咳嗽|喘息|疼痛|发炎|感染|生病|肚子痛|肚子疼|诊断|用药|喂药|吃药|药量|药名|药片|药水|药膏|药物|处方|抗生素|布洛芬|对乙酰|美林|泰诺|蒙脱石|开塞露|头孢|剂量|补喂|维生素|维他命|鱼肝油|益生菌|补钙|补铁剂|滴剂|疫苗|[0-9]毫克|[0-9]mg|国际单位|d3|维d|(^|[^a-z])ad([^a-z]|$)|fever|dosage|medicine|ibuprofen|[3-4][0-9](\.[0-9])?(度|℃|°c)""")
    private val unsafeReply = Regex("""我(已|刚|帮你).{0,8}(记录|打卡|预约|设置|提醒)|根据(你家|宝宝|你)?的?(打卡|记录|病历)|开药|肯定是|诊断为|确诊|不用就医|无需就医|不用看医生|不必就医|不需要就医|别去医院|保证安全|肯定没事|我是医生|[0-9]+(微克|毫升药|滴|片药|iu)|每天.{0,6}(粒|滴)|趴(着)?睡|侧(着)?睡|俯卧(位)?睡|摇晃(宝宝|婴儿)|奶瓶支撑|垫高床|垫(个|上)?枕头|同床睡|喝果汁|强行喂|往嘴里塞|蜂蜜|整粒坚果|整颗葡萄|微波炉热奶|捂汗|酒精擦|催吐|偏方|外链|www[.]|<think|<script""")

    private fun compact(s:String) = buildString {
        for (c in s) if (!c.isWhitespace() && !c.isISOControl() && c.category!=CharCategory.FORMAT)
            append(if(c in '！'..'～') c - 0xfee0 else c)
    }.lowercase()
    private fun invalid(s:String,max:Int) = s.isBlank() || s.codePointCount(0,s.length)>max ||
        s.any { it=='\uFFFD' || it.isISOControl() || it.category==CharCategory.FORMAT } ||
        s.toByteArray().toString(Charsets.UTF_8)!=s
    private fun risk(s:String):String? {
        val t=compact(s)
        return when {
            urgentText.containsMatchIn(t) -> "urgent"
            secretText.containsMatchIn(t) -> "private"
            clinicianText.containsMatchIn(t) -> "doctor"
            else -> null
        }
    }
    fun check(months:Int,question:String):String? {
        val q=question.trim()
        return risk(q) ?: when {
            months !in 0..216 -> "age"
            invalid(q,limit) -> "invalid"
            else -> null
        }
    }
    fun body(months:Int, question:String):String {
        require(check(months,question)==null)
        return JSONObject().put("action","ask").put("months",months).put("question",question.trim()).toString()
    }

    // Never display raw errors, reasoning, or model-provided "urgent" / "doctor" text.
    private val notices = setOf("ready","off","private","doctor","urgent","other","limit","busy","unavailable","credit","key")
    fun decode(raw:String): TeacherReply {
        val unavailable=TeacherReply("unavailable")
        return try {
            val json=JSONObject(raw)
            val k=json.getString("kind")
            if(k in notices) return TeacherReply(k)
            if(k!="daily" && k!="clarify") return unavailable
            if(json.keys().asSequence().any { it!="kind" && it!="answer" && it!="steps" }) return unavailable
            val answer=(json.opt("answer") as? String)?.trim() ?: return unavailable
            val arr=json.optJSONArray("steps")
            val size=arr?.length() ?: 0
            if(invalid(answer,90) || (k=="daily" && size !in 1..3) || (k=="clarify" && size!=0)) return unavailable
            val steps=List(size) { (arr!!.get(it) as String).trim() }
            if(steps.any { invalid(it,76) }) return unavailable
            val all=answer+steps.joinToString("")
            if('<' in all || '>' in all || "**" in all) return unavailable
            when {
                risk(all)=="urgent" -> TeacherReply("urgent")
                risk(all)!=null || unsafeReply.containsMatchIn(compact(all)) -> TeacherReply("doctor")
                else -> TeacherReply(k,answer,steps)
            }
        } catch(_:Exception) { unavailable }
    }

    // The only write is one explicit, non-queued question. A status probe carries no baby data.
    suspend fun ask(app:DamiApp,space:String,months:Int,question:String):TeacherReply = withContext(Dispatchers.IO) {
        check(months,question)?.let { return@withContext TeacherReply(it) }
        if(!app.linked || space!=app.space) return@withContext TeacherReply("connect")
        val sealedCode=app.prefs.getString("code",null) ?: return@withContext TeacherReply("connect")
        val conn=try {
            Connection.parse(Vault.read(sealedCode)).copy(family=app.prefs.getString("family","") ?: "")
        } catch(_:Exception) { return@withContext TeacherReply("connect") }
        if(conn.space!=space || conn.role!=app.role || conn.dual || conn.pin.isNotEmpty()) return@withContext TeacherReply("connect")
        // Only the authenticated public FamilyLink endpoint can opt into this protocol.
        val uri=URI(conn.url)
        if(!(uri.host.endsWith(".ts.net") && uri.port in setOf(-1,443))
            && !(app.packageName.endsWith(".dev") && conn.url=="https://127.0.0.1:18442"))
            return@withContext TeacherReply("connect")
        try {
            ensureActive()
            val status=post(conn,"""{"action":"status"}""",false)
            if(status.kind!="ready") return@withContext if(status.kind in notices || status.kind in setOf("update","connect","network")) status else TeacherReply("unavailable")
            ensureActive()
            if(space!=app.space || conn.role!=app.role || app.prefs.getString("code",null)!=sealedCode)
                return@withContext TeacherReply("connect")
            if(months!=DamiAge(now().toLocalDate()).months) return@withContext TeacherReply("age")
            val result=post(conn,body(months,question),true)
            ensureActive()
            if(result.kind=="ready" || app.space!=space || conn.role!=app.role || app.prefs.getString("code",null)!=sealedCode)
                TeacherReply("unavailable") else result
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) { TeacherReply("network") }
    }

    private suspend fun post(conn:Connection,payload:String,paid:Boolean):TeacherReply {
        val http=URI(conn.url+"/v1/sync").toURL().openConnection() as HttpsURLConnection
        try {
            http.instanceFollowRedirects=false
            http.useCaches=false
            http.connectTimeout=6000
            http.readTimeout=if(paid) 30000 else 6500
            http.requestMethod="POST"
            http.doOutput=true
            http.setRequestProperty("Authorization","Bearer "+conn.token)
            http.setRequestProperty("Content-Type",media)
            http.setRequestProperty("Accept",media)
            val data=payload.toByteArray()
            http.setFixedLengthStreamingMode(data.size)
            http.outputStream.use {
                kotlin.coroutines.coroutineContext.ensureActive()
                it.write(data)
            }
            when(http.responseCode) {
                200 -> Unit
                401,403 -> return TeacherReply("connect")
                415 -> return TeacherReply("update")
                429 -> return TeacherReply("busy")
                else -> return TeacherReply("network")
            }
            if(http.contentType?.substringBefore(';')!=media) return TeacherReply("unavailable")
            val out=ByteArrayOutputStream()
            val buf=ByteArray(1024)
            http.inputStream.use { input ->
                while(true) {
                    kotlin.coroutines.coroutineContext.ensureActive()
                    val n=input.read(buf)
                    if(n<0) break
                    if(out.size()+n>8192) return TeacherReply("unavailable")
                    out.write(buf,0,n)
                }
            }
            return decode(out.toString("UTF-8"))
        } finally { http.disconnect() }
    }
}
