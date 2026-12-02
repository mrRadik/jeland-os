package ru.jeland.os.navigation

import org.junit.Assert.*
import org.junit.Test
import ru.jeland.os.navigation.comaps.*

class CoMapsDrivingSearchTest {
    @Test fun addressSearchKeepsExactHousesThenGroupsByNearestStreetAndSortsNumerically() {
        fun address(index:Int,name:String,metres:Double,city:String="Чебаркуль")=
            CoMapsResult(index,NavigationPlace(name,GeoPoint(54.98,60.36),locality=city,distanceMetres=metres))
        val query=CoMapsAddressSearch("Мир 10 Чебаркуль")
        assertEquals("Чебаркуль 10 Мир",query.prefixQuery)
        val ranked=query.rank(listOf(
            address(1,"Мира, 10",300.0),address(2,"улица Мира, 10",305.0),
            address(3,"Мирная, 11",150.0),address(4,"Мирная, 2",160.0),address(5,"Мира, 1",280.0),
            address(6,"Мира, 10",3_000.0,"Миасс"),address(7,"Мира, 2",400.0)
        ))
        assertEquals(listOf(1,6,4,3,5,7),ranked.map {it.index})
        assertNull(CoMapsAddressSearch("Мир").prefixQuery)
        assertEquals("12А Мир",CoMapsAddressSearch("Мир, 12А").prefixQuery)
    }

    @Test fun zoomWidensWithSpeedAndHoldsThroughThresholdJitterAndBadFixes() {
        val zoom=CoMapsDrivingZoom()
        fun fix(kmh:Double,at:Long)=zoom.update(kmh/3.6,at)
        fix(0.0,1_000);assertEquals(18,zoom.level)
        fix(24.0,2_000);assertEquals(18,zoom.level)
        fix(21.0,3_000);assertEquals(18,zoom.level)
        fix(100.0,4_000);fix(100.0,5_000);assertEquals(15,zoom.level)
        fix(77.0,6_000);fix(Double.NaN,7_000);fix(74.0,5_500);assertEquals(15,zoom.level)
        fix(0.0,8_000);fix(0.0,9_000);assertEquals(18,zoom.level)
    }
}
