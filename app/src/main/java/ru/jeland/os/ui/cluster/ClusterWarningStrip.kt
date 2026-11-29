package ru.jeland.os.ui.cluster

import android.graphics.*
import ru.jeland.os.core.*

/** Common warning rack for every native named signal; messages never hide lamp icons. */
internal class ClusterWarningStrip(private val assets:ClusterOemAssets) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    fun drawIndicators(c:Canvas,state:ClusterPanelState,text:Int,labels:ClusterLabels,design:ClusterDesign,backdrop:Boolean=false,dark:Boolean=true) {
        val native=state.indicators?:ClusterJ7Indicators.fallback(state.lamps)
        ClusterIndicatorLayout.place(ClusterJ7Indicators.presentation(native),false,design).filterNot {it.header}.forEach {slot->
            // Additional lamps can sit over the map. Fade contrast into the map around the glyph.
            if(backdrop&&slot.y<ClusterIndicatorLayout.FOOTER_TOP) {
                val x=slot.x+slot.size/2
                val y=slot.y+slot.size/2
                val radius=slot.size*.64f
                val tint=if(dark)Color.argb(190,7,19,30)else Color.argb(190,237,245,250)
                paint.shader=RadialGradient(x,y,radius,intArrayOf(tint,tint,tint and 0x00FFFFFF),
                    floatArrayOf(0f,.47f,1f),Shader.TileMode.CLAMP)
                c.drawCircle(x,y,radius,paint)
                paint.shader=null
            }
            assets.drawNative(c,slot.indicator,slot.x,slot.y,slot.size,labels.km=="km",text)
        }
    }
}
