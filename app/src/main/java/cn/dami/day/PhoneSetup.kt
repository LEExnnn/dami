package cn.dami.day

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit

internal enum class NoticeAccess { PERMISSION, APP, CHANNEL, ON }
internal enum class SetupStep(val title: String) {
    ENABLE("这台手机的提醒"), NOTICE("手机通知"), CLOCK("准时提醒"), CARD("小芽大弹窗")
}

/** System grants are read from Android, never copied from a backup or another family member. */
internal data class SetupCheck(
    val enabled: Boolean, val notices: NoticeAccess, val precise: Boolean,
    val wantsCards: Boolean, val overlayGranted: Boolean
) {
    val steps get() = buildList {
        if (!enabled) add(SetupStep.ENABLE)
        add(SetupStep.NOTICE)
        add(SetupStep.CLOCK)
        if (wantsCards) add(SetupStep.CARD)
    }
    fun done(step: SetupStep) = when (step) {
        SetupStep.ENABLE -> enabled
        SetupStep.NOTICE -> notices == NoticeAccess.ON
        SetupStep.CLOCK -> precise
        SetupStep.CARD -> wantsCards && overlayGranted
    }
    val missing get() = steps.filterNot(::done)
    val complete get() = missing.isEmpty()
    val canPromptOutside get() = enabled && notices == NoticeAccess.ON && !complete
    fun suggest(role: Role?) = role?.carer == true && enabled && !complete
}

internal const val OPEN_SETUP = "cn.dami.day.PHONE_SETUP"
internal fun setupIntent(context: Context) = Intent(context, MainActivity::class.java)
    .setAction(OPEN_SETUP).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

/**
 * A local, non-blocking reminder to finish configuring this phone. No alarms, wake locks,
 * polling, foreground service or record of unlocks. USER_PRESENT is only observed while
 * a setup step is outstanding and Android is already keeping the process alive.
 */
internal class PhoneSetup(private val app: DamiApp) {
    private val main = Handler(Looper.getMainLooper())
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val today get() = now().toLocalDate().toString()
    private fun key(field: String) = "setup/${app.role?.code}/$field"
    private fun today(field: String) = app.prefs.getString(key(field), null) == today
    private var watching = false
    private val unlock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_USER_PRESENT) afterUnlock()
        }
    }
    private val show = Runnable { presentIfNeeded() }
    private val noteTag = "dami-setup"
    private val noteId = 7301

    fun check(): SetupCheck {
        val r = app.reminders
        return SetupCheck(app.alerts, r.noticeAccess(), r.precise(), r.overlay.optedIn, r.overlay.granted())
    }
    var automatic: Boolean
        get() = app.prefs.getBoolean(key("automatic"), true)
        set(value) {
            app.prefs.edit {
                putBoolean(key("automatic"), value)
                if (value) remove(key("later"))
            }
            refresh()
            app.notifyChange()
        }

    private fun incomplete() = app.role?.carer == true && app.alerts && automatic && check().suggest(app.role)
    fun suggest(): Boolean = !today("later") && incomplete()

    // An optional, once-per-device walkthrough belongs only inside the app. Never
    // subscribe to unlocks or send a settings notification for an OEM switch.
    fun suggestOnOpen(): Boolean = app.role?.carer == true && app.alerts && automatic &&
        !today("later") && (!check().complete || !app.powerSetup.reviewed)

    /** Both the close button and Android back mean "leave me alone today". */
    fun later() {
        app.prefs.edit { putString(key("later"), today) }
        cancelNotice()
        refresh()
    }

    fun onGuideOpened() {
        cancelNotice()
        // Leaving the app for a system settings screen must not create another prompt.
        stopWatching()
    }

    /** User explicitly asks for a follow-up at the next unlock. */
    fun remindAtUnlock() {
        app.prefs.edit { remove(key("later")); remove(key("shown")) }
        refresh()
    }

    private fun cancelNotice() { runCatching { manager.cancel(noteTag, noteId) } }

    private fun stopWatching() {
        main.removeCallbacks(show)
        if (watching) {
            runCatching { app.unregisterReceiver(unlock) }
            watching = false
        }
    }

    fun refresh() {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { refresh() }; return }
        // Finishing voluntarily ends an earlier deferral. A later permission
        // loss is a new issue. Keep the daily limit on unsolicited unlock hints.
        if (today("later") && app.alerts && check().complete) {
            app.prefs.edit { remove(key("later")) }
        }
        val eligible = incomplete() && app.reminders.canShow()
        if (!eligible || today("later")) cancelNotice()
        if (!eligible) {
            stopWatching()
        } else if (!watching) {
            watching = runCatching {
                // SystemUI can run under a separate UID. USER_PRESENT is a
                // protected system-only action. Do not add any other actions here.
                ContextCompat.registerReceiver(app, unlock, IntentFilter(Intent.ACTION_USER_PRESENT),
                    ContextCompat.RECEIVER_EXPORTED)
            }.isSuccess
        }
    }

    fun afterUnlock() {
        // USER_PRESENT and BOOT_COMPLETED may both arrive on the first unlock.
        if (app.role?.carer != true || !app.alerts || !automatic || today("shown") || today("later")) return
        main.removeCallbacks(show)
        main.postDelayed(show, 720L)
    }

    private fun presentIfNeeded() {
        val r = app.reminders
        val role = app.role ?: return
        if (today("shown") || !suggest() || r.visible || r.overlay.protectedPage ||
            !r.overlay.screenReady() || r.overlay.busy || r.popup.value != null) return
        val state = check()
        if (!state.canPromptOutside) return
        val text = when (state.missing.firstOrNull()) {
            SetupStep.CLOCK -> "打开「闹钟和提醒」，定时更准。"
            SetupStep.CARD -> "允许悬浮窗，用微信时也能看到我。"
            else -> return
        }
        val title = "开好提醒还差 ${state.missing.size} 步"
        // Never take over the screen with a settings Activity. A tap is required.
        val card = r.overlay.setupCard(role, title, text)
        if (postNote(title, text, card) || card) {
            app.prefs.edit { putString(key("shown"), today) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun postNote(title: String, text: String, silent: Boolean): Boolean {
        if (!app.reminders.canShow()) return false
        val target = PendingIntent.getActivity(app, noteId, setupIntent(app),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val note = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify).setContentTitle("小芽 · $title")
            .setContentText("点这里继续设置。$text")
            .setStyle(NotificationCompat.BigTextStyle().bigText("点这里继续设置。$text"))
            .setContentIntent(target).setAutoCancel(true).setOnlyAlertOnce(true)
            .setSilent(silent).setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setTimeoutAfter(60 * 60_000L).build()
        return runCatching { manager.notify(noteTag, noteId, note) }.isSuccess
    }
}
