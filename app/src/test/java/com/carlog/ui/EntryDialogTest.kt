package com.carlog.ui

import android.view.MotionEvent
import androidx.compose.ui.test.junit4.createComposeRule
import com.carlog.presentation.components.EventPartDialog
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** BUG-281: тап мимо окна ввода закрывал его вместе со всем набранным */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class)
class EntryDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `тап мимо окна запчасти не выбрасывает введённое`() {
        var dismissed = false
        composeRule.setContent { EventPartDialog(initial = null, onDismiss = { dismissed = true }, onConfirm = {}) }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            val dialog = ShadowDialog.getLatestDialog()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(0, 0, action, -500f, -500f, 0)
                dialog.onTouchEvent(event)
                event.recycle()
            }
        }
        composeRule.waitForIdle()
        assertFalse("окно закрылось", dismissed)
    }
}
