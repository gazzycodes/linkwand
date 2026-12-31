package com.urujlabs.linkwand.core

import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** Finds the pairing code in the brightness of one camera frame. */
class Scan {
    private val reader = QRCodeReader()
    private val hints = mapOf(DecodeHintType.TRY_HARDER to true)
    private var n = 0

    /** Looks at the middle of the frame, a little wider every other time. */
    fun look(y: ByteArray, w: Int, h: Int, stride: Int = w): String? {
        n++
        val side = minOf(w, h) * (if (n % 2 == 0) 9 else 7) / 10
        val src = PlanarYUVLuminanceSource(y, stride, h, (w - side) / 2, (h - side) / 2, side, side, false)
        return try {
            reader.decode(BinaryBitmap(HybridBinarizer(src)), hints).text
        } catch (_: ReaderException) {
            null
        } finally {
            reader.reset()
        }
    }
}
