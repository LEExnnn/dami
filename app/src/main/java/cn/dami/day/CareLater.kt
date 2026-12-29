package cn.dami.day

/** Companion pages for the family notebook. They neither create nor acknowledge an alarm. */
fun quietAdvice(page:CarePage,age:DamiAge):Advice {
    val infant = age.months in 0..11
    return when(page) {
        CarePage.MILK -> Advice(
            "尊重饥饱信号，先观察再决定要不要继续。",
            listOf(
                CareStep("先停，再看小芽","先确认呼吸和脸色正常。抱住他，头和身体有支撑，稍稍坐起。先让他缓一缓，不平躺喂，也不支着奶瓶让他自己喝。"),
                CareStep("奶具检查","按说明确认奶具组装和流速。"),
                CareStep("看他还想不想喝","主动找奶、张嘴时再试。奶瓶略倾斜，顺着他的节奏，中间可以停。闭嘴、扭头或推开就结束。记录实际喝的，别为了凑数追着喂。"),
                CareStep("反复出问题","反复打挺、呛咳、拒奶、明显疼痛或尿量变少，及时就医。不能呼吸或有效咳嗽、发不出声、发青或叫不醒，立即拨 120。",true)
            ),listOf(Source.BOTTLE,Source.CUES,Source.URGENT,Source.COUGH,Source.CALL),
            listOf(CarePage.HELP,CarePage.STORAGE))
        CarePage.STORAGE -> Advice(
            "晚上整理明早的奶时，照护甲确认日期，照护乙拆洗奶瓶和吸管。把奶的种类、取出和开喂时间说清楚。",
            listOf(
                CareStep("冻母乳怎么解冻","先用日期最早、保存合格的。放冰箱冷藏室过夜，或密封后用温水解冻。不用微波炉，不直接上火煮，不把解冻的母乳再冻回去。"),
                CareStep("解冻后的母乳","一直冷藏在 4℃ 或以下，从彻底解冻时起 24 小时内用。回到室温或温热后 2 小时内用。按先到的期限，时间不清就不用。"),
                CareStep("喝过的母乳","宝宝嘴碰过奶嘴，剩下的母乳在这顿结束后 2 小时内用完，也不能超出前面的期限。拿不准就丢弃。"),
                CareStep("奶粉另外算","奶粉并非无菌。先洗手，用安全的水，严格按罐身冲调要求和医生指导，先量水再按比例放粉，不自行稀释或加浓。一次现冲一顿。"),
                CareStep("刚冲好的配方奶","室温放置从冲好算不超过 2 小时，从开始喂算不超过 1 小时，取更早的时间。喂完剩下的直接丢弃，不留到下一顿。",true),
                CareStep("每次用完就洗","洗手，拆开瓶身、奶嘴、吸管和阀门。用专用干净盆和刷子清洗，冲净小孔，在清洁处完全自然晾干。按产品说明及儿保要求消毒，别拿用过的抹布擦干。")
            ),listOf(Source.STORAGE,Source.FORMULA,Source.BOTTLE_WASH),
            listOf(CarePage.MILK))
        CarePage.NIGHT -> Advice(
            "大人交接时说明最近一次入睡和醒来的时间。",
            listOf(
                CareStep("看困意，别卡分钟",sleepRange(age)+" 这是整天的参考。眼神不再跟着玩、打哈欠、烦躁时，试试收玩具、调暗灯光。小睡变了就跟着调整。"),
                CareStep(if(infant)"一岁以内，每次放下都注意" else "睡前检查环境",
                    (if(infant) BABY_BED+" " else "检查床周围有没有绳带、缝隙和跌落风险。")+"大人困了就换手，不抱着孩子在沙发、扶手椅上睡着。",true),
                CareStep("夜里醒了","先看呼吸、脸色、冷热和尿布，轻声安抚。再看看有没有饥饿信号，按家人和儿保商量的办法喂。别默认是长牙、口渴或需要加奶。"),
                CareStep("交给下一位","记下真正睡着、醒来和喝奶的时间。告诉换手的人哪种安抚有用。突然异常哭闹、反应差或呼吸困难，立即求助。")
            ),listOf(Source.HOURS,Source.SLEEP,Source.CUES,Source.URGENT,Source.CRY),
            listOf(CarePage.TEETH))
        CarePage.PLAY -> Advice(
            "从熟悉的小游戏开始，给孩子适应时间。",
            listOf(
                CareStep("今天试一试",age.band.play),
                CareStep("他不想玩也可以","挑清醒、舒服的时候。等他回应，模仿他的表情。扭头或烦了就停，面对面说话、唱歌、翻布书都可以。"),
                CareStep("先把小东西收起来","在地上玩，大人留在身边。先清走小零件、纽扣电池和绳子，远离热水、窗边、楼梯和水盆。"),
                CareStep("照护乙想去锻炼时","先商量谁抱、谁做饭，听到另一人说「我接好了」，再记接手和碰头时间。没接好就先不走。"),
                CareStep("和儿保聊一聊","游戏是陪伴的点子，不用打分。如果原来会的本领消失，或一直担心小芽听、看、动和交流的情况，尽早咨询儿科。")
            ),listOf(Source.VISITS,Source.PLAY,Source.PLAYMAT,Source.HIDE,Source.BOX,Source.HOURS,Source.HELP),
            listOf(CarePage.CLINIC))
        CarePage.TEETH -> Advice(
            "观察孩子的具体表现，必要时请医生判断。",
            listOf(
                CareStep("牙龈不舒服","洗净双手，用干净手指轻揉牙龈。合格牙胶按说明放冷藏室降温，别冻硬，也不要挂在脖子上。大人在旁看着。"),
                CareStep("第一颗牙露出来就刷","每天早晚由大人用小头软毛牙刷轻刷，每颗牙的里外都刷到。未满 3 岁，非高氟饮水地区每次用米粒大小的含氟牙膏。避免吞咽，牙膏由大人保管。当地饮水高氟或拿不准时先问口腔医生。"),
                CareStep("别把生病当长牙","发热、腹泻、明显拒奶或精神异常，联系儿科。不要自行给药或用麻醉凝胶。难叫醒、呼吸异常立即求救。",true)
            ),listOf(Source.TOOTH,Source.BRUSH,Source.PASTE,Source.TEETH,Source.URGENT),
            listOf(CarePage.NIGHT,CarePage.CLINIC))
        CarePage.CLINIC -> Advice(
            "准备好最近的记录和想向医生了解的问题。",
            listOf(
                CareStep("先核对真实预约","满 6、8、12、18、24 个月都是可以和儿保沟通的节点。按机构给的预约单去，不因生日自动预约或新增通知。"),
                CareStep("吃得怎么样",when(age.months) {
                    in 6..8 -> "现在是否适合多一餐？什么时候从稠泥过渡到细碎？把吃过的谷粉、肉菜、蛋和鱼虾种类说清楚，问清富铁食物怎么搭。"
                    in 9..11 -> "喝奶和餐次怎么搭？能不能咀嚼软碎、用小杯喝水？反复呛咳或拒食的情况需要评估吗？"
                    in 12..23 -> "能怎样分家里的饭菜？还有哪些质地不容易吃？确认奶类、含铁食物、加餐、杯子和牙齿清洁。"
                    else -> "带上近几天的饮食记录，讨论当前年龄适合的安排。"
                }),
                CareStep("带上包装和医嘱","请医生核对成分、用量和是否需要，不能凭空白记录补用。",true),
                CareStep("看一段时间的变化","带上儿童保健手册，问身长、体重和头围的变化。再聊睡眠、排便、皮肤、牙齿和新本领。异常症状及时就医，不等预约日。")
            ),listOf(Source.VISITS,Source.ASSESS,Source.D3,Source.NUTRITION,Source.TOOTH),
            listOf(CarePage.AGE,CarePage.ALLERGY))
        else -> error("该页面使用独立的照护工具")
    }
}
