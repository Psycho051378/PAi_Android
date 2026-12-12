package com.pai.android.agent.vision

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalOcrTest {

    @Test
    fun recognizesRussianTextOnDevice() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val image = File(context.cacheDir, "ocr_sample.png")
        if (!image.isFile) {
            InstrumentationRegistry.getInstrumentation().context.assets
                .open("ocr_sample.png")
                .use { input -> image.outputStream().use { output -> input.copyTo(output) } }
        }
        val text = LocalOcr(context).recognize(image, "ru")
        assertNotNull("Tesseract returned no text", text)
        assertTrue("OCR result: $text", text!!.contains("ПРИВЕТ", ignoreCase = true))
        assertTrue("OCR result: $text", text.contains("123"))
    }
}
