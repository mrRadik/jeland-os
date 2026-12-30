package ru.jeland.os.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayFrameCropTest {
    @Test fun portraitStreamRespondsToHorizontalPanAtBaseZoom() {
        for (target in CarPlayMapTarget.entries) {
            val left = carPlayFrameCrop(.75, 1200, 800, target.defaults.copy(focusX=.25f))
            val right = carPlayFrameCrop(.75, 1200, 800, target.defaults.copy(focusX=.75f))
            assertTrue(left.left < right.left)
            assertEquals(left.right-left.left,right.right-right.left,.0001f)
        }
    }

    @Test fun portraitCropMaintainsProportionsAndAdjustsFocus() {
        val sourceAspect=16.0/9
        val options=CarPlayFrameOptions(focusX=.35f)
        val crop=carPlayFrameCrop(sourceAspect,720,960,options)
        assertEquals(.35f,(crop.left+crop.right)/2,0.0001f)
        assertEquals((.75/sourceAspect).toFloat(),crop.right-crop.left,0.0001f)
        assertEquals(1f,crop.top-crop.bottom,0.0001f)
    }

    @Test fun clusterCropCanKeepTheBottomOfTheSourceInView() {
        val crop=carPlayFrameCrop(16.0/9,1920,720,CarPlayFrameOptions(focusY=.75f))
        assertEquals(0f,crop.bottom,0.0001f)
        assertEquals(2f/3,crop.top,0.0001f)
        assertEquals(1f,crop.right-crop.left,0.0001f)
    }

    @Test fun entireFrameKeepsTheWholeSourceWithoutStretching() {
        val layout=carPlayFrameLayout(16.0/9,800,1200,CarPlayFrameOptions(fill=false))
        assertEquals(800,layout.width)
        assertEquals(450,layout.height)
        assertEquals(375,layout.y)
        assertEquals(CarPlayFrameCrop(0f,0f,1f,1f),layout.crop)
    }

    @Test fun zoomClampsCropToSourceEdges() {
        val crop=carPlayFrameCrop(1.0,600,600,CarPlayFrameOptions(zoom=2f,focusX=1f,focusY=0f))
        assertEquals(CarPlayFrameCrop(.5f,.5f,1f,1f),crop)
    }
}
