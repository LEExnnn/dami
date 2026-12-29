package cn.dami.day

import android.app.ActivityManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.edit

internal enum class PhoneBrand(val label: String, val id: String) {
    VIVO("vivo", "vivo"), IQOO("iQOO", "iqoo"), OTHER("通用安卓", "other");

    val vivoFamily get() = this != OTHER
    companion object {
        // Some iQOO devices use vivo for both brand and manufacturer. Prefer an
        // explicit iQOO label but do not guess a model from a device identifier.
        fun detect(brand: String?, maker: String?, model: String?): PhoneBrand {
            val names = listOfNotNull(brand, maker, model).map { it.trim().lowercase() }
            return when {
                names.any { it.startsWith("iqoo") || it.startsWith("vivo iqoo") } -> IQOO
                names.any { it.startsWith("vivo") } -> VIVO
                else -> OTHER
            }
        }
    }
}

internal enum class PowerStep(val title: String, val id: String) {
    START("自启动","start"), BACKGROUND("后台运行","background"), BATTERY("省电限制","battery")
}

internal enum class PowerStatus(val label: String) {
    CHECK("待核对"), CONFIRMED("本人确认"), RESTRICTED("系统限制中"),
    OPTIMIZED("仍在优化"), EXEMPT("系统已允许"), SKIPPED("已跳过");

    val accepted get() = this==CONFIRMED || this==EXEMPT
    val pending get() = !accepted && this!=SKIPPED
}

internal data class AndroidPower(val restricted: Boolean?, val exempt: Boolean?) {
    // A negative isBackgroundRestricted does not certify any OEM switch.
    fun status(step: PowerStep, decision: String?): PowerStatus = when {
        step==PowerStep.BATTERY && exempt==true -> PowerStatus.EXEMPT
        step==PowerStep.BACKGROUND && restricted==true -> PowerStatus.RESTRICTED
        decision=="skip" -> PowerStatus.SKIPPED
        step==PowerStep.BATTERY && exempt==false -> PowerStatus.OPTIMIZED
        decision=="confirmed" -> PowerStatus.CONFIRMED
        else -> PowerStatus.CHECK
    }

    fun canConfirm(step: PowerStep) = when (step) {
        PowerStep.START -> true
        PowerStep.BACKGROUND -> restricted!=true
        PowerStep.BATTERY -> exempt==null
    }
}

internal data class PowerCheck(
    val brand: PhoneBrand, val system: AndroidPower,
    val decisions: Map<PowerStep,String?>, val reviewed: Boolean
) {
    fun status(step: PowerStep) = system.status(step,decisions[step])
    val pending get() = PowerStep.entries.filter { status(it).pending && decisions[it]!="skip" }
    val checked get() = PowerStep.entries.all { status(it).accepted }
}

/** Local, per phone. No identity, sync changes, record writes or alarm scheduling. */
internal class PowerSetup(private val app: DamiApp) {
    val detected = PhoneBrand.detect(Build.BRAND, Build.MANUFACTURER, Build.MODEL)
    private val prefs get() = app.prefs
    private val prefix = "power-guide/v1/${Build.VERSION.SDK_INT}/"
    val selected get() = PhoneBrand.entries.find { it.id==prefs.getString(prefix+"choice", null) }
    val brand get() = selected ?: detected
    private fun key(field: String, forBrand: PhoneBrand = brand) = prefix+forBrand.id+"/"+field
    val reviewed get() = prefs.getBoolean(key("reviewed"),false)

    fun select(choice: PhoneBrand?) {
        prefs.edit { putString(prefix+"choice",choice?.id) }
        app.notifyChange()
    }

    private fun reading() = AndroidPower(
        if (Build.VERSION.SDK_INT>=28) runCatching {
            app.getSystemService(ActivityManager::class.java)?.isBackgroundRestricted
        }.getOrNull() else null,
        runCatching { app.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(app.packageName) }.getOrNull()
    ).also { system ->
        // A restriction applies to this package, independent of the brand tab.
        // Clear old positive confirmations on every observation, including a
        // return to Home without opening the guide. Leave skips untouched.
        val stale = PowerStep.entries.filterNot(system::canConfirm).flatMap { step ->
            PhoneBrand.entries.map { key(step.id, it) }
        }.filter { prefs.getString(it, null) == "confirmed" }
        if (stale.isNotEmpty()) prefs.edit { stale.forEach { remove(it) } }
    }

    fun check(): PowerCheck {
        val system=reading()
        val decisions=PowerStep.entries.associateWith { prefs.getString(key(it.id), null) }
        return PowerCheck(brand,system,decisions,reviewed)
    }

    fun confirm(step: PowerStep): Boolean {
        if (!reading().canConfirm(step)) { app.notifyChange(); return false }
        store(step,"confirmed")
        return true
    }

    fun skip(step: PowerStep) = store(step,"skip")
    fun reset(step: PowerStep) = store(step,null)
    private fun store(step: PowerStep, value: String?) {
        prefs.edit { putString(key(step.id),value) }
        app.notifyChange()
    }

    // Dismissal is not approval of any individual switch.
    fun finish() {
        if (!reviewed) {
            prefs.edit { putBoolean(key("reviewed"),true) }
            app.notifyChange()
        }
    }
}
