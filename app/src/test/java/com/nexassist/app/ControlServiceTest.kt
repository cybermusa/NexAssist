package com.nexassist.app

import android.app.NotificationManager
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ControlServiceTest {
    private val service = Robolectric.buildService(ControlService::class.java).create().get()

    private fun begin(notifications: Boolean) {
        shadowOf(service.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(notifications)
        service.beginSession("Musa") {}
    }

    @Test fun `nothing floats on screen when the notification can offer Stop`() {
        begin(notifications = true)
        assertNull(service.chip)
    }

    @Test fun `a Stop button floats on screen when notifications are off`() {
        begin(notifications = false)
        assertNotNull(service.chip)
        service.endSession()
        assertNull(service.chip)
    }
}
