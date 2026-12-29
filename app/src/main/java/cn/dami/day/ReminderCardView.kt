package cn.dami.day

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.*
import kotlin.math.min
import kotlin.math.roundToInt

/** The window is only as large as the card. Android retains input focus in
 * the other app. No full-screen surface, outside-touch listener or key hooks. */
@SuppressLint("ViewConstructor") // Runtime-only WindowManager content. Never inflated from XML.
internal class ReminderCardView(
    context: Context,
    item: FloatingCue,
    private val choose: (ReminderCardView, FloatingAction) -> Unit,
    private val resized: () -> Unit
) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private fun dp(x: Int) = (x * density).roundToInt()
    private val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val ink = 0xff173a32.toInt()
    private val pine = 0xff12604d.toInt()
    private val pale = 0xffe4f2e9.toInt()
    private val muted = 0xff435f55.toInt()
    private val insets = if (landscape) 14 else 18
    private val label = text(15, pine, true)
    private val title = text(24, ink, true)
    private val body = text(18, muted, false)

    private fun pill(fill: Int, radius: Int) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(fill)
    }
    private fun text(size: Int, color: Int, heavy: Boolean) = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP,size.toFloat())
        typeface = Typeface.create("sans-serif", if (heavy) Typeface.BOLD else Typeface.NORMAL)
        includeFontPadding = false
        setLineSpacing(dp(3).toFloat(), 1.06f)
        if (Build.VERSION.SDK_INT >= 28) isFallbackLineSpacing = true
    }

    private fun View.action(a: FloatingAction, color: Int, radius: Int) {
        isFocusable = true
        filterTouchesWhenObscured = true
        background = RippleDrawable(ColorStateList.valueOf(0x30000000),pill(color,radius),null)
        setOnClickListener { choose(this@ReminderCardView, a) }
    }

    private fun button(name: String, a: FloatingAction, primary: Boolean): TextView {
        val v = object: TextView(context) {
            override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
        }
        v.apply {
            gravity=Gravity.CENTER
            text=name
            includeFontPadding=false
            setTextColor(if(primary) Color.WHITE else pine)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface=Typeface.DEFAULT_BOLD
            minHeight=dp(54)
            setPadding(dp(5),dp(11),dp(5),dp(11))
            action(a, if(primary) pine else pale, 17)
        }
        return v
    }

    private fun closeButton() = object:View(context) {
        private val stroke=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap=Paint.Cap.ROUND
            strokeWidth=dp(2).coerceAtLeast(2).toFloat()
        }
        init {
            contentDescription="收起大弹窗"
            action(FloatingAction.CLOSE,Color.TRANSPARENT,24)
        }
        override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
        override fun onDraw(c: Canvas) {
            val x=width/2f; val y=height/2f; val d=dp(6).toFloat()
            stroke.color=0xdfffffff.toInt()
            c.drawCircle(x,y,dp(17).toFloat(),stroke)
            stroke.color=muted
            c.drawLine(x-d,y-d,x+d,y+d,stroke)
            c.drawLine(x+d,y-d,x-d,y+d,stroke)
        }
    }

    private fun portrait(): View {
        val art = object:FrameLayout(context) {
            private val p=Paint(Paint.ANTI_ALIAS_FLAG)
            private fun star(c:Canvas,x:Float,y:Float,s:Float,color:Int) {
                p.color=color
                val path=Path().apply {
                    moveTo(x,y-s)
                    quadTo(x,y,x+s*.78f,y)
                    quadTo(x,y,x,y+s)
                    quadTo(x,y,x-s*.78f,y)
                    quadTo(x,y,x,y-s)
                    close()
                }
                c.drawPath(path,p)
            }
            override fun onDraw(c:Canvas) {
                val w=width.toFloat(); val h=height.toFloat()
                val rx=min(w*.47f,h*.74f)
                p.color=0xffffe6a7.toInt()
                c.drawCircle(w/2,h*.51f,h*.47f,p)
                star(c,w/2-rx*.82f,h*.33f,h*.085f,0xffedaa45.toInt())
                star(c,w/2+rx*.83f,h*.22f,h*.069f,0xff579c83.toInt())
                star(c,w/2+rx*.97f,h*.63f,h*.049f,0xffe8ac48.toInt())
                p.color=0xff85b99b.toInt()
                c.drawCircle(w/2-rx*.97f,h*.66f,dp(3).toFloat(),p)
            }
        }
        art.setWillNotDraw(false)
        val image=ImageView(context).apply {
            setImageResource(R.drawable.dami)
            scaleType=ImageView.ScaleType.FIT_CENTER
            importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        art.addView(image, FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT,Gravity.CENTER))
        return art
    }

    init {
        orientation=VERTICAL
        gravity=Gravity.CENTER_HORIZONTAL
        setPadding(dp(insets),dp(6),dp(insets),dp(if(landscape) 12 else 18))
        layoutDirection=LAYOUT_DIRECTION_LTR
        background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xffffedbc.toInt(),0xfffffaf0.toInt(),Color.WHITE,Color.WHITE)).apply {
                cornerRadius=dp(28).toFloat()
                setStroke(dp(1).coerceAtLeast(1),Color.WHITE)
            }
        clipToOutline=true
        elevation=dp(12).toFloat()
        // Header and actions stay reachable while large system fonts scroll the message.
        val head=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL }
        label.gravity=Gravity.START or Gravity.CENTER_VERTICAL
        label.maxLines=1
        label.ellipsize=TextUtils.TruncateAt.END
        head.addView(label,LayoutParams(0,WRAP_CONTENT,1f))
        head.addView(closeButton(),LayoutParams(dp(48),dp(48)))
        addView(head,LayoutParams(MATCH_PARENT,WRAP_CONTENT).apply { rightMargin= -dp(7) })

        val words=LinearLayout(context).apply {orientation=VERTICAL; gravity=Gravity.CENTER}
        title.gravity=if(landscape) Gravity.START else Gravity.CENTER
        body.gravity=title.gravity
        words.addView(title,LayoutParams(MATCH_PARENT,WRAP_CONTENT))
        words.addView(body,LayoutParams(MATCH_PARENT,WRAP_CONTENT).apply {topMargin=dp(8)})
        val story=LinearLayout(context).apply {
            orientation=if(landscape) HORIZONTAL else VERTICAL
            gravity=Gravity.CENTER
            setPadding(0,dp(2),0,dp(6))
            val compact=resources.configuration.fontScale>1.24f || resources.configuration.screenHeightDp<640
            val height=if(landscape) 109 else if(compact) 115 else 150
            addView(portrait(),LayoutParams(if(landscape)dp(138) else MATCH_PARENT,dp(height)))
            if (landscape) addView(words,LayoutParams(0,WRAP_CONTENT,1f).apply {leftMargin=dp(6)})
            else addView(words,LayoutParams(MATCH_PARENT,WRAP_CONTENT).apply {topMargin=dp(12)})
        }
        val scroll=ScrollView(context).apply {
            overScrollMode=OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(story,FrameLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT))
        }
        addView(scroll,LayoutParams(MATCH_PARENT,WRAP_CONTENT,1f))

        val row=LinearLayout(context).apply {
            gravity=Gravity.CENTER
            val large=resources.configuration.fontScale>1.36f && !landscape
            orientation=if(large) VERTICAL else HORIZONTAL
            fun slot(gap: Boolean) = if(large) LayoutParams(MATCH_PARENT,WRAP_CONTENT).apply {if(gap)topMargin=dp(8)}
                else LayoutParams(0,MATCH_PARENT,1f).apply {if(gap)leftMargin=dp(10)}
            val secondary=if(item.canDelay) button("10 分钟后",FloatingAction.LATER,false)
                else button(if(item.setup) "先收起" else "知道啦",FloatingAction.CLOSE,false)
            val primary=button(if(item.setup) "继续设置" else if(item.preview)"回到小芽" else "去看看",FloatingAction.OPEN,true)
            if(large) {
                addView(primary,slot(false)); addView(secondary,slot(true))
            } else {
                addView(secondary,slot(false)); addView(primary,slot(true))
            }
        }
        addView(row,LayoutParams(MATCH_PARENT,WRAP_CONTENT).apply { topMargin=dp(if(landscape) 6 else 14) })
        update(item)
    }

    fun update(item: FloatingCue) {
        label.text=item.label
        title.text=item.title
        body.text=item.body
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isAttachedToWindow) resized()
    }

    override fun onMeasure(w: Int, h: Int) {
        val available = MeasureSpec.getSize(h)
        val cap = min(available, (resources.displayMetrics.heightPixels * (if(landscape) .92f else .84f)).roundToInt())
        super.onMeasure(w, if(cap>0) MeasureSpec.makeMeasureSpec(cap,MeasureSpec.AT_MOST) else h)
    }

    fun params(): WindowManager.LayoutParams {
        val width=min(dp(if(landscape) 520 else 374), resources.displayMetrics.widthPixels-dp(32))
        // Android can treat even a translucent full-display dim layer as
        // an obscuring window. Keep the shadow local to the card.
        val flags=WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        return WindowManager.LayoutParams(width,WRAP_CONTENT,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags, PixelFormat.TRANSLUCENT).apply {
            gravity=Gravity.CENTER
            title="小芽日记 · 提醒卡片"
        }
    }
}
