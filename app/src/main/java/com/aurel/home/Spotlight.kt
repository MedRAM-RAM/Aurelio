package com.aurel.home

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ViewFlipper
import kotlin.math.abs

/** Paged artwork with a persistent contrast gradient, including while posters load. */
fun MobileUi.spotlight(items: List<StremioCore.MetaPreview>, open: ((StremioCore.MetaPreview) -> Unit)? = null): View {
    val pages = ViewFlipper(activity)
    val height = (activity.resources.configuration.screenWidthDp * 1.12f).toInt().coerceIn(290,510)
    pages.layoutParams = lp(h=dp(if (open == null) 300 else height))
    pages.background = shape(p.surfaceHigh,Shape.LG)
    pages.clipToOutline = true
    val titles = items.take(5)
    for ((index,m) in titles.withIndex()) {
        val card = FrameLayout(activity)
        card.addView(poster(m.poster,1,1), FrameLayout.LayoutParams(-1,-1))
        card.addView(View(activity).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x44000000,0x00000000,0x88000000.toInt(),0xFF09090B.toInt()))
        },FrameLayout.LayoutParams(-1,-1))
        val info = column().apply { setPadding(dp(18),0,dp(18),dp(20)) }
        info.addView(text(m.name, TypeStyle.HeadlineMedium,Color.WHITE).apply {
            maxLines=2
            ellipsize=android.text.TextUtils.TruncateAt.END
            setShadowLayer(6f,0f,1f,Color.BLACK)
        })
        val kind = activity.getString(if (m.type=="series") R.string.discover_show else R.string.discover_movie)
        info.addView(text(listOfNotNull(kind,m.year?.toString()).joinToString("   ·   "),TypeStyle.LabelLarge,Color.WHITE))
        if (titles.size>1) {
            val dots = row()
            for (i in titles.indices) dots.addView(View(activity).apply {
                background=shape(if (i==index) Color.WHITE else 0x66FFFFFF,Shape.FULL)
            },lp(dp(if (i==index) 20 else 5),dp(5),end=5))
            info.addView(dots,lp(top=14))
        }
        card.addView(info,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        pages.addView(card)
    }
    if (open != null) {
        pages.isFocusable = true
        pages.setOnClickListener { open(titles[pages.displayedChild]) }
        pages.setInAnimation(activity,android.R.anim.fade_in)
        pages.setOutAnimation(activity,android.R.anim.fade_out)
        var start = 0f
        pages.setOnTouchListener { v,event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> start=event.x
                MotionEvent.ACTION_UP -> {
                    val delta=(event.x-start)*(if(rtl) -1 else 1)
                    if (abs(delta)<dp(36)) v.performClick()
                    else if(delta<0) pages.showNext() else pages.showPrevious()
                }
            }
            true
        }
    }
    return pages
}
