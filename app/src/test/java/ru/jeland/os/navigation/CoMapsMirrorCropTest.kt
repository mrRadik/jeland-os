package ru.jeland.os.navigation

import org.junit.Assert.*
import org.junit.Test
import ru.jeland.os.navigation.comaps.*

class CoMapsMirrorCropTest {
    @Test fun trackingMovesTheCameraAnchorLowerWithoutChangingOverlayBounds() {
        val viewport=coMapsViewport(1000,1200,100,0,following=true,minimumFollowOffset=34)!!
        assertEquals(100,viewport.top)
        assertEquals(1200,viewport.bottom)
        assertEquals(1140,viewport.bottom-viewport.followOffset)
        assertEquals(1140,(viewport.cameraTop+viewport.bottom)/2)
        val browsing=coMapsViewport(1000,800,100,50,following=false)!!
        assertEquals(browsing.top,browsing.cameraTop)
        assertEquals(0,browsing.followOffset)
    }
    @Test fun smallMapHasRoomForTheCarAboveTheBottomOverlay() {
        val viewport=coMapsViewport(400,220,40,20,following=true,minimumFollowOffset=44,camera=CoMapsCamera.OVERVIEW)!!
        assertEquals(50,viewport.followOffset)
        assertEquals(150,(viewport.cameraTop+viewport.bottom)/2)
        assertEquals(100,viewport.bottom-viewport.cameraTop)
    }
    @Test fun compactCameraPlacesTheMarkerInTheLowerPartOfTheMap() {
        val viewport=coMapsViewport(560,330,40,0,following=true,minimumFollowOffset=44,camera=CoMapsCamera.OVERVIEW)!!
        assertEquals(271,viewport.bottom-viewport.followOffset)
        assertEquals(271,(viewport.cameraTop+viewport.bottom)/2)
    }
    @Test fun mirrorShowsMoreRoadAheadOfTheCarThanBehindIt() {
        val viewport=CoMapsViewport(30,600,700,140)
        val crop=coMapsMirrorCrop(600,800,540,270,viewport)!!
        val carY=viewport.bottom-viewport.followOffset
        assertEquals(600,crop.width)
        assertEquals(.82,(carY-crop.top)/crop.height.toDouble(),.01)
    }
    @Test fun portraitSourceKeepsLowerVehicleAreaAndExcludesOverlayBands() {
        val crop=coMapsMirrorCrop(1000,1000,560,330,CoMapsViewport(200,1000,850,65))!!
        assertEquals(1000,crop.width)
        assertEquals(850,crop.top+crop.height)
        assertTrue(crop.top>=200)
        assertTrue("The vehicle above the bottom guidance offset stays visible",785 in crop.top until crop.top+crop.height)
    }
    @Test fun wideSourceCropsSidesWithoutStretchingOrLosingVerticalArea() {
        val crop=coMapsMirrorCrop(1920,720,490,294,CoMapsViewport(80,1920,650,50))!!
        assertTrue(crop.left>0)
        assertEquals(80,crop.top)
        assertEquals(570,crop.height)
        assertEquals(490.0/294,crop.width.toDouble()/crop.height,.01)
    }
    @Test fun transientZeroSizesAreSkippedAndStaleViewportStaysInsideFrame() {
        assertNull(coMapsMirrorCrop(0,720,560,330,null))
        assertNull(coMapsMirrorCrop(1920,720,0,330,null))
        val crop=coMapsMirrorCrop(480,240,560,330,CoMapsViewport(500,1920,1000,50))!!
        assertTrue(crop.left>=0&&crop.top>=0)
        assertTrue(crop.left+crop.width<=480&&crop.top+crop.height<=240)
        assertTrue(crop.width>0&&crop.height>0)
    }
}
