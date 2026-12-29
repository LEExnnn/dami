package cn.dami.day

enum class CarePage(val title:String,val caption:String,val kind:Kind) {
    HANDOVER("照护交接","日常协作示例",Kind.HAND),
    AGE("长大一点怎么带","看这个月，也能提前看下一阶段",Kind.PLAY),
    MENU("今天吃什么","一周轮换、做法和吃过的记录",Kind.MEAL),
    EAT("怎么加辅食","从米糊到软饭，水果和喝水",Kind.COOK),
    ALLERGY("新食材和过敏","怎么试、怎么记，出现反应怎么办",Kind.MEAL),
    HELP("噎住和紧急情况","先求助，别等 APP 回复",Kind.HAND),
    DIAPER("尿布和红屁屁","什么时候换、怎么洗、哪些情况要看医生",Kind.DIAPER),
    BATH("今天要不要洗澡","洗澡频率、两人配合、玩水安全",Kind.BATH),
    MILK("喝奶时怎么配合","观察饥饱，注意节奏",Kind.FIRST),
    STORAGE("存奶和洗奶具","冻奶、配方奶和清洗分开看",Kind.STORE),
    NIGHT("睡觉和夜里醒来","晨觉、黄昏觉、放下睡的安全",Kind.BED),
    PLAY("今天陪小芽玩什么","跟着本领玩，慢慢熟悉照护者",Kind.PLAY),
    TEETH("出牙和刷牙","牙胶、清洁和需要留意的变化",Kind.WASH),
    CLINIC("儿保带什么去问","喂养、身长体重、皮肤、补充剂",Kind.VISIT),
    SOURCES("这些建议从哪里来","参考资料与适用范围",Kind.NOTE)
}

data class CareStep(val heading:String,val body:String,val alert:Boolean=false)
// Only explicitly selected, non-urgent explanations may start folded. A new
// or renamed topic defaults to visible. Emergency pages always stay complete.
private val foldableCare = setOf(
    "从米糊到粥","水果和水","餐次从哪里来",
    "换之前","便后清洁","发现红屁屁","大一点注意什么","抱离水边再记",
    "看看奶瓶","看他还想不想喝","夜里醒了","他不想玩也可以","吃得怎么样"
)
internal fun alwaysShowCare(page:CarePage, index:Int, step:CareStep) =
    index==0 || step.alert || page==CarePage.HELP || page==CarePage.ALLERGY ||
        step.heading !in foldableCare

data class Advice(
    val home:String, val steps:List<CareStep>, val refs:List<Source>,
    val related:List<CarePage> = emptyList()
)

const val URGENT_SIGNS="呼吸困难、嘴唇发青、突然发软、叫不醒、抽搐，或哭声异常尖弱、持续哭不停，立即求助。"
const val ALLERGY_SIGNS="进食后突然喘、声音嘶哑、吞咽困难、口唇舌喉肿、脸色明显苍白或发青、发软或反应差，有一项就拨 120。反复剧烈呕吐，或起疹子（如荨麻疹）又呕吐，也要立即拨 120。别等出疹或发青。"
const val ALLERGY_ACTION="如果医生给小芽开过肾上腺素自动注射器，立即按急救方案使用，同时拨 120。即使好转也要去急诊。"
const val MEAL_BALANCE="这是一顿的点子。全天要留意富铁食物，谷物也要换着吃，别长期只用米粉。只在已吃惯的食材里选。"
const val MEAL_HYGIENE="洗净果蔬，米粥、菜泥现做现吃。先分出这一小份，吃剩的直接丢弃，不留到下一顿。"
const val SAFER_MOUTH="全程坐直、有大人近看。整颗坚果、整粒葡萄、硬生块、黏团和带骨带刺的食物都不喂。"
const val BABY_BED="每次入睡都仰卧放下，用独立、坚实、平坦的婴儿床，移开枕头、松软被褥和玩具。"
const val TASTES="一次只加一种新食物，从少量开始，观察 3～5 天，适应后再加下一种。"
const val ONLY_EXAMPLE="仅作搭配示范。每样都要家人确认吃惯，没确认的先不做。"
const val GROWTH_SCOPE="适用于健康足月宝宝。看小芽的吞咽、饥饱反应和儿保意见，不按生日强行加量或换质地。"

fun sleepTitle(last:Entry?) = when(last?.kind) {
    Kind.WAKE,Kind.AWAKE -> "上次醒来"
    null -> "最近睡醒"
    else -> "上次入睡"
}

fun sleepRange(age:DamiAge) = when(age.months) {
    in 4..11 -> "4～11 个月每天合计约 12～16 小时，包括小睡。"
    in 12..35 -> "1～2 岁每天合计约 11～14 小时，包括小睡。"
    else -> "请和儿保医生确认当前阶段需要的睡眠。"
}

val growthSources=listOf(Source.NUTRITION,Source.ASSESS,Source.READY,Source.WHO)
val menuSources=listOf(Source.NUTRITION,Source.READY,Source.IRON,Source.SOFT,Source.CLEAN,Source.SHAPE,Source.FISH,Source.ALLERGY,Source.LEFTOVERS)

fun careAdvice(page:CarePage,age:DamiAge):Advice {
    val band=age.band
    val infant=age.months<12
    return when(page) {
        CarePage.HELP -> Advice("",
            listOf(
                CareStep("不能呼吸、发青或叫不醒等危急情况","立即拨 120，开免提。报地址、实际年龄和呼吸情况。两人在场，一人呼救，一人马上施救。",true),
                CareStep("噎住了，不能有效咳嗽或出声","仍清醒就立即按实际年龄施救，听急救人员指导。"+when(age.months){
                    in 0..11 -> "未满 1 岁，交替做 5 次拍背和 5 次胸部冲击，不能冲击腹部。"
                    in 12..59 -> "满 1 岁的儿童，交替做 5 次拍背和 5 次腹部冲击。"
                    else -> "未满 1 岁交替做 5 次拍背和 5 次胸部冲击，不能冲击腹部。满 1 岁的儿童交替做 5 次拍背和 5 次腹部冲击。"
                }+" 每下后检查，异物排出就停。仍堵着且清醒就重复。",true),
                CareStep("噎住后失去反应","立即放到坚实平面，按 120 指导开始心肺复苏，从胸外按压开始。只取看得见且容易取出的异物。严重噎住即便解除也要就医。",true),
                CareStep("还能大声咳、正常吸气","停止喂食，让他继续咳，守在旁边。不要盲抠、灌水或强行喂东西。咳不出、哭不出或吸不进气，按严重噎住立即求救施救。"),
                CareStep("进食后疑似严重过敏",ALLERGY_SIGNS+ALLERGY_ACTION,true),
                CareStep("还要留心这些信号",URGENT_SIGNS,true),
                CareStep("平时两位大人一起练","建议参加当地红十字会或医院的婴幼儿急救实操培训。紧急时先救人，不等查手机或打卡。")
            ),listOf(Source.CALL,Source.URGENT,Source.HELP,Source.AIRWAY,Source.COUGH,Source.REACTION,Source.ANAPHYLAXIS,Source.INFANT_REACTION))
        CarePage.EAT -> Advice(
            "进餐前洗手，确认食物的质地和温度。",
            listOf(
                CareStep("准备好了吗","能在支撑下坐直、头颈稳定，见到食物会张嘴，能把食物咽下。频繁呛咳就先停，找儿保或儿科评估。"),
                CareStep("这阶段的餐次",band.rhythm+" 食量由少到多，闭嘴或转头就停，不追喂。"),
                CareStep("从米糊到粥",band.texture+" 白粥不能替代所有富铁食物。搭配已经适应的肉类或强化铁谷粉，谷物也可以轮换。"),
                CareStep("水果和水","满 6 个月开始辅食后，可按能力试软水果，硬果去核煮软压泥，不必统一等到一岁。用小敞口杯随餐试几口安全饮用水，别用果汁代替。"),
                CareStep("这份辅食吃不完",MEAL_HYGIENE),
                CareStep("安全比吃完重要",SAFER_MOUTH+" 不在车里或推车里喂。满一岁前不给蜂蜜，不用普通牛奶当主饮，不额外加盐、酱油或糖。",true),
                CareStep("餐次从哪里来","这里采用国家卫健委 WS/T 678—2020 的分段。世卫组织对哺乳婴幼儿的餐次建议分段不同，不把两套数字相加。")
            ),growthSources+listOf(Source.WATER,Source.CUES,Source.AVOID,Source.CHOKE,Source.SOFT,Source.IRON,Source.LEFTOVERS),
            listOf(CarePage.MENU,CarePage.ALLERGY,CarePage.HELP))
        CarePage.ALLERGY -> Advice(
            "新食物请与监护人核实，进食时留意反应。",
            listOf(
                CareStep("出现急症马上求助",ALLERGY_SIGNS+ALLERGY_ACTION,true),
                CareStep("每次只试一样","选小芽身体好、有人能留意反应的时候。"+TASTES+" 生病期间先不试新食物。"),
                CareStep("鸡蛋、鱼虾等要分开确认","按适龄质地充分做熟。无需无故推迟常见过敏原，吃惯后可纳入日常。严重湿疹、已知过敏或既往有反应，先请医生指导。别给整粒坚果或一坨坚果酱。"),
                CareStep("只有少量皮疹，精神和呼吸都正常","先停可疑食物，守在身边，及时联系儿科。不自行复试。又有呕吐、喘等其他症状，或迅速加重、怀疑严重过敏，立即拨 120。安全后再记食材、量、时间和反应。",true),
                CareStep("清单怎样更可靠","把可疑食材移到「暂不吃」，当面告知每位照护人。换品牌也要重新核对配料和过敏原标签，不能仅凭菜单排除风险。")
            ),listOf(Source.NUTRITION,Source.ALLERGY,Source.READY,Source.REACTION,Source.ANAPHYLAXIS,Source.INFANT_REACTION,Source.CLEAN,Source.CHOKE,Source.CALL),
            listOf(CarePage.MENU,CarePage.HELP))
        CarePage.DIAPER -> Advice(
            "按实际情况查看尿布，保持皮肤清洁干爽。",
            listOf(
                CareStep("先摸一摸、看一看","发现湿了或便便了就及时换，别等下一次提醒。没有每天必须用够几片的要求。"),
                CareStep("换之前","先洗手，备好尿布、温水和干净软巾。"+band.diaper),
                CareStep("便后清洁","用温水轻柔清洁，留意皮肤褶皱。轻轻拍干，别用力来回擦。换好后再洗手。"),
                CareStep("发现红屁屁","保持干爽，检查纸尿裤是否过紧，不用爽身粉或刺激性清洁品。护理用品先问家长，不自行上药。"),
                CareStep("什么时候找医生","红疹不退、变重或扩散，伴发热、明显不舒服，或尿量较平时明显减少、拒奶，尽快就医。",true)
            ),listOf(Source.DIAPER,Source.RASH,Source.URGENT),
            listOf(CarePage.BATH))
        CarePage.BATH -> Advice(
            "请结合天气、个人需要和皮肤状况安排。",
            listOf(
                CareStep("看今天脏不脏、累不累",if(infant) "一岁内通常不必天天洗全身。清醒、心情好时洗，刚吃饱、很饿或太困就缓一缓。平时清洁脸、颈、手和尿布区。"
                    else "玩出汗、沾了泥或食物就按需洗，注意皮肤是否干燥。脸、手和尿布区及时清洁。"),
                CareStep("先把东西拿齐","一人先放好毛巾、衣物、纸尿裤，调好温水再让宝宝入水。用手腕或手肘试水，温暖不烫。"),
                CareStep("一人专心扶，另一人递东西","水浅也不能离手去接电话、开门、找毛巾或打卡。必须离开时，把宝宝一起抱走。游泳时同样始终近身扶护。",true),
                CareStep("大一点注意什么",band.bath),
                CareStep("抱离水边再记","用毛巾包好，轻拍干皮肤褶皱，穿好衣裤。换手先听到对方说「我接好了」。")
            ),listOf(Source.BATH,Source.WEEK,Source.SWIM),listOf(CarePage.DIAPER))
        else -> quietAdvice(page,age)
    }
}

/** A reference for the existing focus, never a new schedule or notification. */
fun readingFor(kind:Kind?,age:DamiAge):Pair<CarePage,String> = when(kind) {
    Kind.WAKE,Kind.READY -> CarePage.DIAPER to age.band.diaper
    Kind.MEAL,Kind.COOK -> CarePage.MENU to "看看家人确认过的食材和今天的做法。"
    Kind.WALK,Kind.BACK,Kind.STROLL,Kind.AFTERWALK -> CarePage.HANDOVER to
        "先确认谁接手、几点回家。带上尿布和换洗衣物。"
    Kind.BEDPREP -> CarePage.BATH to "今天要洗澡吗？先备好睡衣、毛巾和干净尿布。"
    Kind.LAST -> CarePage.TEETH to "长出第一颗牙后，记得由大人帮忙刷牙。"
    Kind.STORE,Kind.WASH,Kind.CLEAN -> CarePage.STORAGE to "怎么解冻、剩奶怎么处理、奶瓶怎么洗？"
    Kind.CHECK_A,Kind.CHECK_B -> CarePage.CLINIC to "先核对医嘱、包装和今天的记录，不凭空白记录补喂。"
    Kind.PLAY -> CarePage.PLAY to age.band.play
    Kind.FIRST,Kind.AFTER,Kind.NOON -> CarePage.MILK to "扭头或打挺就停一停，安抚后再看他愿不愿意喝。"
    Kind.DUSK -> CarePage.NIGHT to "有时玩得兴奋其实已经困了。先找个安静的地方。"
    else -> CarePage.NIGHT to sleepRange(age)
}
