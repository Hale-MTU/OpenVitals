package tech.mmarca.openvitals.ui.components

import android.view.Window
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

class SecureWindowHoldsTest {

    private val window = mockk<Window>(relaxed = true)

    @Test
    fun `the window stays secure until the last holder leaves`() {
        SecureWindowHolds.hold(window)
        SecureWindowHolds.hold(window)
        verify(exactly = 1) { window.addFlags(FLAG_SECURE) }

        SecureWindowHolds.release(window)
        verify(exactly = 0) { window.clearFlags(any()) }

        SecureWindowHolds.release(window)
        verify(exactly = 1) { window.clearFlags(FLAG_SECURE) }
    }

    @Test
    fun `a window held again after it was let go is secure again`() {
        SecureWindowHolds.hold(window)
        SecureWindowHolds.release(window)

        SecureWindowHolds.hold(window)

        verify(exactly = 2) { window.addFlags(FLAG_SECURE) }
    }
}
