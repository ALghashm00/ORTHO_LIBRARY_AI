package com.ortho.library.ai.data

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File

object PdfValidator {
    /** Opens the file with the platform PDF engine and returns its page count. Throws on invalid PDF. */
    fun pageCount(file: File): Int {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val count = renderer.pageCount
                require(count > 0) { "PDF has no pages" }
                return count
            }
        }
    }
}
