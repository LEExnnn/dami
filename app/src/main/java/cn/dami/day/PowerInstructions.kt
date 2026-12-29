package cn.dami.day

internal fun PowerStep.searchWord(brand: PhoneBrand) = when(this) {
    PowerStep.START -> "自启动"
    PowerStep.BACKGROUND -> if (brand.vivoFamily) "后台耗电管理" else "后台运行"
    PowerStep.BATTERY -> "电池优化"
}

internal fun PowerStep.byHand(brand: PhoneBrand): String = when(this) {
    PowerStep.START -> if (brand.vivoFamily)
        "设置 → 应用与权限 → 权限管理 → 权限 → 自启动。打开「小芽日记」右边的开关。"
        else "在手机设置里搜「自启动」或「应用启动管理」，允许「小芽日记」自启动。没有这项可以跳过。"
    PowerStep.BACKGROUND -> if (brand.vivoFamily)
        "设置 → 电池 → 后台耗电管理（或后台高耗电）→ 小芽日记 → 允许后台高耗电。"
        else "长按「小芽日记」图标，点应用信息 → 电池，打开「允许后台使用」或「允许后台活动」。"
    PowerStep.BATTERY -> "设置里搜「电池优化」，选全部应用 → 小芽日记 → 不优化。也可能叫「无限制」。有的手机把这项合在后台运行里。"
}

internal fun PowerStep.instruction(brand: PhoneBrand, page: PowerPage?): String = when(page) {
    PowerPage.START_LIST -> "找到「小芽日记」，打开右边的自启动开关，再返回小芽。"
    PowerPage.BACKGROUND_LIST -> "点「小芽日记」，选「允许后台高耗电」，再返回小芽。"
    PowerPage.OPTIMIZATION_LIST -> "选「所有应用」→「小芽日记」→「不优化」。若看到「允许后台使用」，点这行选「无限制」。"
    PowerPage.APP_INFO -> when {
        this==PowerStep.BATTERY -> "点「电池」或「耗电管理」，只给小芽选「无限制」或「不优化」。"
        brand.vivoFamily -> "点「电池」或「耗电管理」，允许小芽后台运行。也可能叫「允许后台高耗电」。"
        else -> "点「电池」，打开「允许后台活动」或「允许后台使用」，再返回小芽。"
    }
    PowerPage.APP_BATTERY -> when {
        this==PowerStep.BATTERY -> "点「允许后台使用」这一行，选「无限制」或「不优化」，再返回小芽。"
        brand.vivoFamily -> "允许小芽后台运行，可能叫「允许后台高耗电」或「允许后台使用」。"
        else -> "打开小芽的「允许后台使用」或「允许后台活动」，再返回小芽。"
    }
    PowerPage.SETTINGS -> when {
        this==PowerStep.START && brand.vivoFamily -> "在设置顶部搜「自启动」，点进去，打开「小芽日记」右边的开关，再返回。"
        this==PowerStep.BACKGROUND && brand.vivoFamily -> "搜「后台耗电管理」或「后台高耗电」，点「小芽日记」，选「允许后台高耗电」。"
        else -> byHand(brand)
    }
    null -> byHand(brand)
}

internal fun PowerStep.goLabel(brand: PhoneBrand, page: PowerPage?) = when {
    page==PowerPage.SETTINGS -> "去设置搜「${searchWord(brand)}」"
    this==PowerStep.START -> "去开自启动"
    this==PowerStep.BACKGROUND -> "去开后台运行"
    else -> "去改小芽的省电限制"
}
