package cn.dami.day

import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

/** One device, one small window. No service, continuous polling, usage access or screen capture. */
internal class ReminderOverlay(private val app:DamiApp) {
    private val main = Handler(Looper.getMainLooper())
    private val waiting = AtomicInteger()
    private val items = LinkedHashMap<String, FloatingCue>()
    private var current: FloatingCue? = null
    private var view: ReminderCardView? = null
    private var manager: WindowManager? = null
    private var watching = false
    private var retiring = false
    @Volatile private var presenting = false
    @Volatile var protectedPage = false
        set(value) {
            field = value
            if (value) clear()
        }
    val busy get() = presenting || waiting.get() != 0
    val optedIn get() = app.prefs.getBoolean("floatingCards", true)
    fun granted(): Boolean = runCatching { Settings.canDrawOverlays(app) }.getOrDefault(false)
    fun enabled() = optedIn && granted()

    fun enable(allow: Boolean) {
        app.prefs.edit { putBoolean("floatingCards", allow) }
        if (!allow) clear()
        app.phoneSetup.refresh()
        app.notifyChange()
    }

    fun accessPage(): Intent {
        // On Android 11+ stock Settings shows a list. Several vendors still
        // honour the package URI, so provide it together with the app's name.
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, ("package:" + app.packageName).toUri())
        return if (intent.resolveActivity(app.packageManager) != null) intent
               else Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
    }

    fun screenReady(): Boolean = runCatching {
        app.getSystemService(PowerManager::class.java).isInteractive &&
            !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked
    }.getOrDefault(false)

    private fun mayShow(item: FloatingCue): Boolean =
        !app.reminders.visible && !protectedPage && app.role == item.owner &&
            app.space == item.space && enabled() && screenReady() &&
            (item.preview || (app.alerts && runCatching { app.reminders.canShow() }.getOrDefault(false))) &&
            !item.expired(System.currentTimeMillis(), SystemClock.elapsedRealtime())

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) clear()
        }
    }
    private val expire = Runnable { current?.let { dismiss(it.cue.token) } }
    private val resize = Runnable {
        val item = current ?: return@Runnable
        // A display change must not give the reminder another minute.
        detach()
        if (mayShow(item)) attach(item) else clear()
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    /** Called on the existing alarm path. Nothing here can replace a notification. */
    fun offer(cue: Cue, owner: Role, space: String) {
        if (app.reminders.visible || protectedPage || !enabled() || !screenReady()) return
        val item = FloatingCue(cue, owner, space)
        waiting.incrementAndGet()
        main.post {
            try {
                if (!mayShow(item)) return@post
                if (current?.let { it.preview || it.setup } == true) detach()
                if (current?.cue?.token == cue.token) return@post
                items.putIfAbsent(cue.token, item)
                showNext()
            } finally { waiting.decrementAndGet() }
        }
    }

    /** Optional unlock hint. Real care reminders always take precedence. */
    fun setupCard(owner: Role, title: String, text: String): Boolean {
        if (busy || !enabled() || !app.alerts || !app.reminders.canShow()) return false
        val now = System.currentTimeMillis()
        val day = Instant.ofEpochMilli(now).atZone(china).toLocalDate()
        val cue = Cue(day, "phone-setup", Kind.NOTE, now, now + 60_000, title, text)
        val item = FloatingCue(cue, owner, app.space, setup = true)
        if (mayShow(item)) attach(item)
        return current === item
    }

    /** An explicit visual demo, independent of alarm IDs, logs, notifications and daily roles. */
    fun preview(activity: Activity) {
        val who = app.role ?: return
        if (!enabled() || protectedPage || busy) return
        val now = System.currentTimeMillis()
        val day = Instant.ofEpochMilli(now).atZone(china).toLocalDate()
        val cue = Cue(day, "overlay-demo", Kind.NOTE, now, now + 60_000,
            "我来打个招呼！", "看到我，就说明大弹窗开好啦。")
        val item = FloatingCue(cue, who, app.space, preview = true)
        if (!activity.moveTaskToBack(true)) {
            Toast.makeText(app,"请回到桌面再试一次。",Toast.LENGTH_LONG).show()
            return
        }
        // A short in-process delay is enough for the task transition. Never
        // enqueue a fake appointment or consume the real alarm in a demo.
        main.postDelayed({
            if (!busy && mayShow(item)) attach(item)
        }, 900L)
    }

    /** Use an actual test alarm to verify cross-app delivery. It must yield to real work. */
    fun timedPreview(cue: Cue) {
        val owner = app.role ?: return
        if (busy || app.reminders.visible || !app.alerts || !screenReady()) return
        val item = FloatingCue(cue, owner, app.space, preview = true)
        onMain {
            if (!busy && app.alerts && mayShow(item) && app.reminders.canShow()) attach(item)
        }
    }

    /** A sync, correction or 10-minute delay invalidates the exact old token. */
    fun reconcile(live: Map<String, Cue>, caution: String) {
        if (!busy) return
        onMain {
            fun refresh(item: FloatingCue): FloatingCue? {
                if (!mayShow(item)) return null
                if (item.setup) return item.takeIf { app.phoneSetup.suggest() }
                if (item.preview) return item
                val next = live[item.cue.token] ?: return null
                return item.copy(cue = item.cue.copy(job = next.job + caution, until = next.until))
            }
            val updated = items.values.mapNotNull(::refresh)
            items.clear()
            for (item in updated) items[item.cue.token] = item
            val shown = current
            if (shown != null) {
                val fresh = refresh(shown)
                when {
                    fresh == null -> detach()
                    fresh != shown -> {
                        current = fresh
                        view?.update(fresh)
                        setTimeout(fresh)
                    }
                }
            }
            showNext()
        }
    }

    fun dismiss(token: String?) {
        if (token == null || !busy) return
        onMain {
            items.remove(token)
            if (current?.cue?.token == token) {
                detach()
                showNext()
            }
        }
    }

    internal fun clearPreview() = onMain {
        if(current?.preview==true) { detach();showNext() }
    }

    fun clear() = onMain {
        items.clear()
        detach()
    }

    private fun showNext() {
        while (current == null && items.isNotEmpty()) {
            val key = items.keys.first()
            val item = items.remove(key) ?: continue
            if (mayShow(item)) attach(item)
        }
    }

    private fun windowContext(): Context {
        if (Build.VERSION.SDK_INT < 30) return app
        val display = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        return app.createDisplayContext(display).createWindowContext(
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    }

    private fun setTimeout(item: FloatingCue) {
        main.removeCallbacks(expire)
        main.postDelayed(expire, item.remaining(System.currentTimeMillis(), SystemClock.elapsedRealtime()).coerceAtLeast(1))
    }

    private fun attach(item: FloatingCue) {
        try {
            val context = windowContext()
            val wm = context.getSystemService(WindowManager::class.java)
            val card = ReminderCardView(context, item, ::choose) {
                main.removeCallbacks(resize)
                main.post(resize)
            }
            ContextCompat.registerReceiver(app, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
            watching = true
            current = item
            view = card
            manager = wm
            presenting = true
            ViewCompat.setAccessibilityPaneTitle(card, item.title)
            wm.addView(card, card.params())
            if (!mayShow(item)) { clear(); return }
            setTimeout(item)
        } catch (_: RuntimeException) {
            // Permission can disappear between canDrawOverlays and addView.
            // The normal system notification is already posted.
            detach()
        }
    }

    private fun detach() {
        main.removeCallbacks(expire)
        main.removeCallbacks(resize)
        val child = view
        view = null
        current = null
        if (child != null) runCatching { manager?.removeViewImmediate(child) }
        manager = null
        if (watching) {
            watching = false
            runCatching { app.unregisterReceiver(screenOff) }
        }
        presenting = false
        retiring = false
    }

    private fun choose(window: ReminderCardView, action: FloatingAction) {
        if (window !== view || retiring) return
        val item = current ?: return
        if (!mayShow(item)) { clear(); return }
        retiring = true
        val cue = item.cue
        when (action) {
            FloatingAction.CLOSE -> dismiss(cue.token)
            FloatingAction.LATER -> {
                // Keep the window's process priority until the replacement alarm
                // is registered. Reconciliation can already have retired this card.
                app.scope.launch {
                    val ok = runCatching { app.reminders.snoozeFromCard(item) }.getOrDefault(false)
                    main.post {
                        dismiss(cue.token)
                        Toast.makeText(app,if(ok) "好，10 分钟后再提醒" else "这条提醒已改变，请打开小芽核对",Toast.LENGTH_SHORT).show()
                    }
                }
            }
            FloatingAction.OPEN -> {
                // Only this explicit tap starts an Activity. Use the same navigation
                // and unsaved-form/emergency checks as a tap on the notification.
                val open = if (item.setup) setupIntent(app)
                    else if (item.preview) Intent(app, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    else cueIntent(app, cue)
                try {
                    app.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    clear()
                } catch (_: RuntimeException) {
                    dismiss(cue.token)
                    Toast.makeText(app, "请从通知栏或桌面打开小芽。", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}

internal enum class FloatingAction { CLOSE, LATER, OPEN }

internal data class FloatingCue(
    val cue: Cue,
    val owner: Role,
    val space: String,
    val preview: Boolean = false,
    val received: Long = SystemClock.elapsedRealtime(),
    val setup: Boolean = false
) {
    val title get() = owner.label + "，" + cue.message
    // Keep free-form family appointment notes off other apps.
    val body get() = if (cue.kind == Kind.VISIT) "打开小芽查看时间和安排。" else cue.job
    val label get() = if (setup) "小芽日记  ·  手机设置" else if (preview) "小芽日记  ·  试弹" else
        "小芽日记  ·  " + clock(Instant.ofEpochMilli(cue.at).atZone(china).minOfDay())
    val canDelay get() = !preview && (cue.kind.scheduled || cue.kind == Kind.DIAPER)
    fun remaining(now: Long, elapsed: Long) = minOf(cue.until - now, 60_000L - (elapsed - received))
    fun expired(now: Long, elapsed: Long) = remaining(now, elapsed) <= 0
}
