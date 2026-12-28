package com.aurel.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View

/** Last 32 samples, scaled together so upload and download can be compared. */
class TransferTrace(ctx: Context,private val palette: Palette) : View(ctx) {
    private val incoming=FloatArray(32)
    private val outgoing=FloatArray(32)
    private val line=Path()
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth=resources.displayMetrics.density*1.8f
        strokeCap=Paint.Cap.ROUND; strokeJoin=Paint.Join.ROUND
    }
    private var count=0

    fun push(down: Long,up: Long) {
        incoming.copyInto(incoming,0,1)
        outgoing.copyInto(outgoing,0,1)
        incoming[incoming.lastIndex]=down.toFloat()
        outgoing[outgoing.lastIndex]=up.toFloat()
        count=(count+1).coerceAtMost(incoming.size)
        visibility=if(count>1 && (incoming.any { it>0 } || outgoing.any { it>0 })) VISIBLE else GONE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val scale=(height-pen.strokeWidth*2)/maxOf(1f,incoming.max(),outgoing.max())
        val dx=width.toFloat()/incoming.lastIndex
        fun trace(values: FloatArray, ink: Int, fill: Boolean) {
            val start=values.size-count
            line.reset()
            for(i in start..values.lastIndex) {
                val y=height-pen.strokeWidth-values[i]*scale
                if(i==start) line.moveTo(i*dx,y) else line.lineTo(i*dx,y)
            }
            pen.shader=null; pen.color=ink; pen.style=Paint.Style.STROKE
            canvas.drawPath(line,pen)
            if(fill) {
                line.lineTo(width.toFloat(),height.toFloat())
                line.lineTo(start*dx,height.toFloat()); line.close()
                pen.style=Paint.Style.FILL
                pen.shader=LinearGradient(0f,0f,0f,height.toFloat(),palette.alpha(ink,.34f),palette.alpha(ink,0f),Shader.TileMode.CLAMP)
                canvas.drawPath(line,pen)
            }
        }
        trace(incoming,palette.secondary,true)
        trace(outgoing,palette.success,false)
    }
}
