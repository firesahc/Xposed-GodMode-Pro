package com.firesahc.xposed.godmodepro.manager

import com.firesahc.xposed.godmodepro.preview.PreviewRegion
import org.junit.Assert.assertEquals
import org.junit.Test
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size

class RulePreviewTest {
    @Test fun zoomAnchorsFocusAndClampsPanToImage() {
        val size = Size(400f, 400f)
        val focus = Offset(225f, 250f)
        val zoom = ZoomView().transform(size, 0.75f, focus, Offset.Zero, 2f)
        assertEquals(ZoomView(2f, Offset(-25f, -50f)), zoom)
        val moved = zoom.transform(size, 0.75f, focus, Offset(500f, -500f), 1f)
        assertEquals(ZoomView(2f, Offset(100f, -200f)), moved)
        assertEquals(ZoomView(), moved.transform(size, 0.75f, focus, Offset.Zero, .25f))
        assertEquals(8f, moved.transform(size, 0.75f, focus, Offset.Zero, 20f).scale, 0f)
    }

    @Test fun scalesWithDecodedPixels() {
        val region = PreviewRegion(PreviewRegion.Kind.CONTEXT, .125f, .25f, .875f, .5f)
        assertEquals(Crop(50, 200, 300, 200), region.crop(400, 800))
        assertEquals(Crop(25, 100, 150, 100), region.crop(200, 400))
        assertEquals(Crop(10, 5, 60, 5), region.crop(80, 20))
    }

    @Test fun keepsEdgesAndWholeImages() {
        val region = PreviewRegion(PreviewRegion.Kind.CONTEXT, .999f, 0f, 1f, .001f)
        assertEquals(Crop(99, 0, 1, 1), region.crop(100, 30))
        for (regionType in listOf(PreviewRegion.TARGET, PreviewRegion.WINDOW))
            assertEquals(Crop(0, 0, 461, 1024), regionType.crop(461, 1024))
    }
}
