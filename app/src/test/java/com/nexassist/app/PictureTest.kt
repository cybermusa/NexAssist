package com.nexassist.app

import org.junit.Assert.assertEquals
import org.junit.Test

class PictureTest {
    @Test fun `full HD phones are shared at full size`() = assertEquals(1088 to 2400, Picture.size(1080, 2400) { _, _ -> true })
    @Test fun `larger screens come down to full HD`() = assertEquals(1088 to 2400, Picture.size(1440, 3200) { _, _ -> true })
    @Test fun `smaller screens are never enlarged`() = assertEquals(720 to 1600, Picture.size(720, 1600) { _, _ -> true })
    @Test fun `landscape keeps the same quality`() = assertEquals(2400 to 1088, Picture.size(2400, 1080) { _, _ -> true })
    @Test fun `a limited chip gets the best size it supports`() = assertEquals(720 to 1600, Picture.size(1080, 2400) { _, h -> h <= 1920 })
    @Test fun `there is always a size, even if nothing is reported as supported`() = assertEquals(544 to 1200, Picture.size(1080, 2400) { _, _ -> false })
}
