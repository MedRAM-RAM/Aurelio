package com.aurel.home

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.random.Random

/** Offline illustration. Compute geometry once at layout, including on rotation. */
class Horizon(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ridges = mutableListOf<Pair<Path,Int>>()
    private val stars = FloatArray(520)
    private lateinit var sky: Shader
    private lateinit var light: Shader
    private lateinit var sun: Shader

    override fun onSizeChanged(w: Int,h: Int,oldw: Int,oldh: Int) {
        if (w == 0 || h == 0) return
        val x=w*.61f
        val y=h*.36f
        val r=minOf(w,h)*.142f
        sky=LinearGradient(0f,0f,0f,h*.69f,intArrayOf(0xff0d1029.toInt(),0xff444392.toInt(),
            0xffb670ae.toInt(),0xffffac74.toInt()),floatArrayOf(0f,.42f,.71f,1f),Shader.TileMode.CLAMP)
        light=RadialGradient(x,y,3*r,0xbbffa478.toInt(),0x00ff8765,Shader.TileMode.CLAMP)
        sun=LinearGradient(x,y-r,x,y+r,0xfffffce2.toInt(),0xffffa479.toInt(), Shader.TileMode.CLAMP)
        val random=Random(19)
        for(i in stars.indices step 2) {
            stars[i]=random.nextFloat()*w
            stars[i+1]=random.nextFloat()*h*.4f
        }
        ridges.clear()
        listOf(0xff815184,0xff503e7e,0xff272556,0xff13142c).forEachIndexed { layer,color ->
            val path=Path()
            path.moveTo(0f,h.toFloat())
            var noise=0f
            for(i in 0..160) {
                val f=i/160f
                noise=noise*.88f + (random.nextFloat()-.5f)*.025f
                val a=if(layer%2==0) f else 1-f
                val level=.32f+layer*.084f+.18f*a+.065f*kotlin.math.sin(a*9f+layer)+noise
                path.lineTo(w*f,h*level)
            }
            path.lineTo(w.toFloat(),h.toFloat()); path.close()
            ridges.add(path to color.toInt())
        }
    }

    override fun onDraw(c: Canvas) {
        if(!::sky.isInitialized) return
        paint.shader=sky; c.drawPaint(paint)
        paint.shader=null; paint.color=0x90ffffff.toInt(); paint.strokeWidth=resources.displayMetrics.density*.72f
        c.drawPoints(stars,paint)
        paint.color=Color.WHITE; paint.shader=light; c.drawPaint(paint)
        paint.shader=sun; c.drawCircle(width*.61f,height*.36f,minOf(width,height)*.142f,paint)
        paint.shader=null
        for ((path,color) in ridges) { paint.color=color; c.drawPath(path,paint) }
    }
}
