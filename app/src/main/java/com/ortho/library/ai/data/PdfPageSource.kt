package com.ortho.library.ai.data

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File

/** Renders pages of a locally stored PDF; used by the citation jump-to-page viewer. */
class PdfPageSource(file: File) : AutoCloseable {
    private val descriptor: ParcelFileDescriptor =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(descriptor)

    val pageCount: Int get() = renderer.pageCount

    fun render(index: Int, targetWidth: Int = 1200): Bitmap {
        require(pageCount > 0) { "PDF has no renderable pages" }
        val safeIndex = index.coerceIn(0, pageCount - 1)
        renderer.openPage(safeIndex).use { page ->
            val scale = targetWidth.toFloat() / page.width.toFloat()
            val height = (page.height.toFloat() * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(targetWidth, height, Bitmap.Config.ARGB_8888)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bitmap
        }
    }

    override fun close() {
        renderer.close()
        descriptor.close()
    }

    companion object {
        /** Converts a 1-based citation page number to the 0-based renderer index. */
        fun initialIndex(pageNo: Int): Int = (pageNo - 1).coerceAtLeast(0)
    }
}
