package ru.jeland.os.navigation.comaps

import kotlin.math.roundToInt

internal data class CoMapsViewport(val top:Int,val right:Int,val bottom:Int,val followOffset:Int) {
    val cameraTop:Int get()=if(followOffset>0)maxOf(top,bottom-2*followOffset)else top
}

internal data class CoMapsFrameCrop(val left:Int,val top:Int,val width:Int,val height:Int)

/** Crop the unobscured map around the vehicle for a small cluster mirror. */
internal fun coMapsMirrorCrop(width:Int,height:Int,targetWidth:Int,targetHeight:Int,viewport:CoMapsViewport?):CoMapsFrameCrop? {
    if(width<=0||height<=0||targetWidth<=0||targetHeight<=0)return null
    val top=(viewport?.top?:0).coerceIn(0,height-1)
    val bottom=(viewport?.bottom?:height).coerceIn(top+1,height)
    val visibleWidth=(viewport?.right?:width).coerceIn(1,width)
    val visibleHeight=bottom-top
    val ratio=targetWidth.toDouble()/targetHeight
    val cropWidth=minOf(visibleWidth,(visibleHeight*ratio).roundToInt().coerceAtLeast(1))
    val cropHeight=minOf(visibleHeight,(cropWidth/ratio).roundToInt().coerceAtLeast(1))
    val anchor=bottom-(viewport?.followOffset?.takeIf {it>0}?:visibleHeight/2)
    val cropTop=(anchor-cropHeight/2).coerceIn(top,bottom-cropHeight)
    return CoMapsFrameCrop((visibleWidth-cropWidth)/2,cropTop,cropWidth,cropHeight)
}

/** Keep the car near the bottom, with room for its marker even in short map widgets. */
internal fun coMapsViewport(width:Int,height:Int,topOverlay:Int,bottomOverlay:Int,following:Boolean,minimumFollowOffset:Int=0):CoMapsViewport? {
    if(width<=0||height<=0)return null
    var top=topOverlay.coerceIn(0,height)
    var coveredBottom=bottomOverlay.coerceIn(0,height)
    val budget=(height*.8).toInt()
    if(top+coveredBottom>budget) {
        val factor=budget.toDouble()/(top+coveredBottom)
        top=(top*factor).toInt();coveredBottom=(coveredBottom*factor).toInt()
    }
    val bottom=height-coveredBottom
    val visibleHeight=bottom-top
    val markerClearance=minimumFollowOffset.coerceIn(1,(visibleHeight/2).coerceAtLeast(1))
    val targetY=(height*.95).roundToInt()
    val offset=if(following)maxOf(bottom-targetY,markerClearance)else 0
    return CoMapsViewport(top,width,bottom,offset)
}
