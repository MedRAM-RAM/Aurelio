package com.aurel.home

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.view.animation.*
import android.widget.*
import kotlin.math.abs

/** Keep vertical motion in the enclosing ScrollView and leave taps to the buttons. */
private class Carousel(ctx: Context) : ViewFlipper(ctx) {
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var x = 0f
    private var y = 0f
    private var dragging = false
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when(e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x=e.x; y=e.y; dragging=false }
            MotionEvent.ACTION_MOVE -> if (childCount > 1 && abs(x-e.x)>slop && abs(x-e.x)>abs(y-e.y)*1.3) {
                dragging=true
                parent.requestDisallowInterceptTouchEvent(true)
                return true
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if(!dragging) return super.onTouchEvent(e)
        val dx=e.x-x
        when(e.actionMasked) {
            MotionEvent.ACTION_MOVE -> currentView.translationX = dx*.22f
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                dragging=false
                currentView.translationX=0f
                if(e.actionMasked == MotionEvent.ACTION_UP && abs(dx)>slop*2) turn(dx<0)
            }
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action==KeyEvent.ACTION_DOWN && childCount>1 &&
            event.keyCode in listOf(KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT) &&
            findFocus()?.focusSearch(if(event.keyCode==KeyEvent.KEYCODE_DPAD_RIGHT) FOCUS_RIGHT else FOCUS_LEFT)==null) {
            turn(event.keyCode==KeyEvent.KEYCODE_DPAD_RIGHT)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    fun turn(left: Boolean) {
        if(Motion.enabled()) {
            val shift=width*(if(left) .10f else -.10f)
            inAnimation=AnimationSet(true).apply {
                addAnimation(TranslateAnimation(shift,0f,0f,0f)); addAnimation(AlphaAnimation(0f,1f))
                duration=290; interpolator=DecelerateInterpolator()
            }
            outAnimation=AlphaAnimation(1f,0f).apply { duration=190 }
        }
        if (left != (layoutDirection==LAYOUT_DIRECTION_RTL)) showNext() else showPrevious()
    }
}

fun MobileUi.fade(vararg colors: Int) = View(activity).apply {
    background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,colors)
}

fun MobileUi.heroHeight(detail: Boolean = false): Int {
    val width=activity.resources.configuration.screenWidthDp
    val high=activity.resources.configuration.screenHeightDp
    return when {
        width > high -> if(detail) 248 else 306
        detail -> (width*.83f).toInt().coerceIn(255,410)
        else -> minOf((width*1.17f).toInt(),(high*.59f).toInt()).coerceIn(340,555)
    } + if(largeFont) 54 else 0
}

/** The background and transparent title treatment are independent of the portrait cover. */
fun MobileUi.spotlight(items: List<StremioCore.MetaPreview>, open: ((StremioCore.MetaPreview) -> Unit)? = null): View {
    val pages=Carousel(activity)
    val titles=items.take(5)
    val refreshers=mutableListOf<() -> Unit>()
    pages.tag=Runnable { refreshers.forEach { it() } }
    pages.layoutParams=lp(h=dp(heroHeight(open == null)))
    pages.background=shape(p.surfaceHigh,Shape.XL)
    pages.clipToOutline=true
    val config=Config(activity)
    val white=Color.WHITE
    val wrap=FrameLayout.LayoutParams.WRAP_CONTENT
    for ((index,m) in titles.withIndex()) {
        val card=FrameLayout(activity)
        card.addView(Horizon(activity))
        val art=ImageView(activity).apply { scaleType=ImageView.ScaleType.CENTER_CROP }
        card.addView(art,FrameLayout.LayoutParams(-1,-1))
        Posters.load(m.background ?: m.poster,art,wide=true)
        card.addView(fade(0x40000000,0x03000000,0x11000000,0x55060811,0xbb080812.toInt(),0xfa090910.toInt()))
        val info=column().apply {
            gravity=Gravity.CENTER_HORIZONTAL
            setPadding(dp(14),0,dp(14),dp(14))
        }
        val label=text(m.name,TypeStyle.HeadlineMedium,white).apply {
            gravity=Gravity.CENTER; maxLines=2; ellipsize=android.text.TextUtils.TruncateAt.END
            setShadowLayer(8f,0f,2f,Color.BLACK)
        }
        info.addView(label)
        m.logo?.let { logo ->
            val image=ImageView(activity).apply {
                visibility=View.GONE; contentDescription=m.name; scaleType=ImageView.ScaleType.FIT_CENTER
            }
            info.addView(image,lp(dp(minOf(270,(activity.resources.configuration.screenWidthDp*.68f).toInt())),dp(70)))
            Posters.load(logo,image,wide=true) { label.visibility=View.GONE; image.visibility=View.VISIBLE }
        }
        val kind=activity.getString(if(m.type=="series") R.string.discover_show else R.string.discover_movie)
        val facts=listOfNotNull(kind,m.year?.toString(),m.genres.firstOrNull(),m.rating?.let { "★ $it" })
        info.addView(text(facts.joinToString("   ·   "),TypeStyle.LabelLarge,white).apply {
            gravity=Gravity.CENTER; maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.END
        },lp(top=8))
        if(open!=null) {
            val actions=row().apply { gravity=Gravity.CENTER }
            val details=button(activity.getString(R.string.addons_details),icon=Icon.Info,compact=true) { open(m) }
            details.paint(white,0xff101018.toInt())
            actions.addView(details,lp(0,-2,1f,end=8))
            val saved=button("",ButtonKind.Tonal,Icon.Plus,compact=true) {}
            fun updateBookmark() {
                val on=config.watchLater.any { it.id==m.id }
                saved.icon=if(on) Icon.Check else Icon.Plus
                saved.text=activity.getString(if(on) R.string.title_later_remove else R.string.title_later_add)
                saved.isSelected=on
                saved.paint(if(on) 0xff5644a3.toInt() else 0xaa333340.toInt(),white,0x44ffffff)
            }
            updateBookmark()
            refreshers.add(::updateBookmark)
            saved.setOnClickListener {
                config.watchLater=DiscoverCore.toggle(config.watchLater,m)
                updateBookmark()
                (activity as? MainActivity)?.refreshSaved()
            }
            actions.addView(saved,lp(0,-2,1f))
            info.addView(actions,lp(top=10))
            card.isFocusable=true
            card.setOnClickListener { open(m) }
            if (titles.size>1) {
                val dots=row()
                for(i in titles.indices) dots.addView(View(activity).apply {
                    background=shape(if(i==index) white else 0x60ffffff,Shape.FULL)
                },lp(dp(if(i==index) 20 else 5),dp(5),end=5))
                info.addView(dots,lp(-2,-2,top=10))
            }
        }
        card.addView(info,FrameLayout.LayoutParams(-1,wrap,Gravity.BOTTOM))
        pages.addView(card)
    }
    return pages
}
