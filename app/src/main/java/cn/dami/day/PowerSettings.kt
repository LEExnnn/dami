package cn.dami.day

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings

internal enum class PowerPage {
    START_LIST, BACKGROUND_LIST, APP_BATTERY, APP_INFO, OPTIMIZATION_LIST, SETTINGS
}

internal data class PowerTarget(val page: PowerPage, val intent: Intent) {
    // Two different vivo apps can expose pages with the very same label.
    val route get() = page.name+"/"+(intent.component?.flattenToString() ?: intent.action.orEmpty())
}

/**
 * Candidate panels only. OEM components and the AOSP app battery page are not
 * stable contracts. Never depend on them, launch a locked activity or assume
 * a successful launch changed a setting. All navigation is user-initiated.
 */
internal object PowerSettings {
    private const val APP_BATTERY="android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL"

    fun candidates(brand: PhoneBrand, step: PowerStep, appId: String): List<PowerTarget> = buildList {
        val uri=Uri.fromParts("package",appId,null)
        fun vendor(page: PowerPage, pkg: String, name: String) {
            add(PowerTarget(page,Intent().setClassName(pkg,name)))
        }
        when (step) {
            PowerStep.START -> if (brand.vivoFamily) {
                vendor(PowerPage.START_LIST,"com.vivo.permissionmanager",
                    "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
                vendor(PowerPage.START_LIST,"com.iqoo.secure",
                    "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager")
            }
            PowerStep.BACKGROUND -> {
                if (brand.vivoFamily) vendor(PowerPage.BACKGROUND_LIST,"com.vivo.abe",
                    "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity")
                add(PowerTarget(PowerPage.APP_BATTERY,Intent(APP_BATTERY,uri)))
                add(PowerTarget(PowerPage.APP_INFO,Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,uri)))
            }
            PowerStep.BATTERY -> {
                val list=PowerTarget(PowerPage.OPTIMIZATION_LIST,Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                val detail=PowerTarget(PowerPage.APP_BATTERY,Intent(APP_BATTERY,uri))
                // Recent AOSP versions expose the radio buttons in the app's detail panel.
                if (!brand.vivoFamily && Build.VERSION.SDK_INT>=35) { add(detail); add(list) }
                else { add(list); add(detail) }
                add(PowerTarget(PowerPage.APP_INFO,Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,uri)))
            }
        }
        add(PowerTarget(PowerPage.SETTINGS,Intent(Settings.ACTION_SETTINGS)))
    }

    fun safe(info: ActivityInfo, granted: (String)->Boolean): Boolean {
        val app=info.applicationInfo ?: return false
        return info.exported && info.enabled && app.enabled &&
            app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)!=0 &&
            (info.permission.isNullOrEmpty() || granted(info.permission))
    }

    @Suppress("DEPRECATION")
    private fun resolve(context: Context, candidate: PowerTarget): PowerTarget? = try {
        val pm=context.packageManager
        val intent=candidate.intent
        // Requests without a component are also restricted to actual system apps.
        val flag=PackageManager.MATCH_SYSTEM_ONLY
        val named=intent.component
        val infos=if(named!=null) listOf(pm.getActivityInfo(named,flag))
            else pm.queryIntentActivities(intent,flag or PackageManager.MATCH_DEFAULT_ONLY).mapNotNull { it.activityInfo }
        infos.firstOrNull { info ->
            (named==null || (info.packageName==named.packageName && info.name==named.className)) &&
                safe(info) { context.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED }
        }?.let {
            PowerTarget(candidate.page,Intent(intent).setComponent(ComponentName(it.packageName,it.name)))
        }
    } catch (_: PackageManager.NameNotFoundException) { null }
      catch (_: RuntimeException) { null }

    fun available(context: Context, brand: PhoneBrand, step: PowerStep): List<PowerTarget> =
        candidates(brand,step,context.packageName).mapNotNull { resolve(context,it) }

    fun launch(activity: Activity, targets: List<PowerTarget>): PowerTarget? =
        tryTargets(targets) { activity.startActivity(it) }

    internal fun tryPages(targets: List<PowerTarget>, launch: (Intent)->Unit) =
        tryTargets(targets,launch)?.page

    internal fun after(targets: List<PowerTarget>, tried: String?): List<PowerTarget> {
        val index=targets.indexOfFirst { it.route==tried }
        return targets.drop(index+1)
    }

    internal fun tryTargets(targets: List<PowerTarget>, launch: (Intent)->Unit): PowerTarget? {
        for (target in targets) {
            try {
                launch(target.intent)
                return target
            } catch (_: RuntimeException) {
                // Includes a panel disappearing or a vendor rejecting the launch.
            }
        }
        return null
    }
}
