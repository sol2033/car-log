package com.carlog.ui

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.presentation.components.AttachmentCopies
import com.carlog.presentation.components.rememberAttachmentSaver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.robolectric.shadows.ShadowToast

/** Поворот экрана, пока вложение копируется: файл пропадал без сообщения */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AttachmentRotationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val uri = Uri.parse("content://test/1.jpg")
    private val copying = CountDownLatch(1)

    private fun waitFor(condition: () -> Boolean) = composeRule.waitUntil(5_000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    @Test
    fun `поворот во время копирования не теряет файл`() {
        val file = tmp.newFile("IMG_1.jpg")
        var photos = emptyList<String>()
        lateinit var pick: (List<Uri>) -> Unit
        val rotation = StateRestorationTester(composeRule)
        rotation.setContent {
            // Как в окне запчасти: список живёт в самом экране, а не во ViewModel
            var saved by rememberSaveable { mutableStateOf(emptyList<String>()) }
            photos = saved
            pick = rememberAttachmentSaver({ _, _ -> copying.await(5, TimeUnit.SECONDS); file.path }) { saved = saved + it }
        }
        composeRule.runOnIdle { pick(listOf(uri)) }

        rotation.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText(app.getString(R.string.attachment_saving)).assertIsDisplayed()
        copying.countDown()

        waitFor { photos.isNotEmpty() }
        assertEquals("ровно один раз", listOf(file.path), photos)
        assertTrue(file.exists())
    }

    @Test
    fun `несколько файлов за раз добавляются по порядку, неудачные считаются`() {
        var photos = emptyList<String>()
        lateinit var pick: (List<Uri>) -> Unit
        val parallel = AtomicInteger()
        var overlapped = false
        composeRule.setContent {
            var saved by remember { mutableStateOf(emptyList<String>()) }
            photos = saved
            pick = rememberAttachmentSaver({ _, uri ->
                if (parallel.incrementAndGet() > 1) overlapped = true
                Thread.sleep(20)
                parallel.decrementAndGet()
                uri.lastPathSegment!!.takeUnless { it.startsWith("bad") }
            }) { saved = saved + it }
        }
        composeRule.runOnIdle { pick(listOf("1", "bad1", "2", "bad2", "3").map { Uri.parse("content://test/$it") }) }

        waitFor { ShadowToast.getTextOfLatestToast() != null && photos.size == 3 }
        assertEquals(listOf("1", "2", "3"), photos)
        assertEquals(app.getString(R.string.attachments_save_failed, 2), ShadowToast.getTextOfLatestToast())
        assertEquals("одно сообщение на весь набор", 1, ShadowToast.shownToastCount())
        assertFalse("большие снимки не копируются разом", overlapped)
    }

    @Test
    fun `экран закрыли, файл не забрали — он удаляется`() {
        val file = tmp.newFile("IMG_2.jpg")
        val copies = AttachmentCopies()
        val slot = copies.slot("поле")
        copies.copy(slot, listOf({ file.path }))
        waitFor { slot.ready.isNotEmpty() }
        assertTrue(File(file.path).exists())

        copies.onCleared()
        assertFalse(file.exists())
    }
}
