package com.uruj.sidekick.webcam

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.util.Size
import android.view.Surface
import com.uruj.sidekick.link.CamLine

/** Compresses what the camera draws on [surface], on the phone's own video chip. */
class Encoder(size: Size, rate: Int, bits: Int, handler: Handler, private val picture: (ByteArray, Boolean) -> Unit, private val broke: () -> Unit) {
    val surface: Surface
    private val codec: MediaCodec = MediaCodec.createEncoderByType(TYPE)
    private var words = ByteArray(0)
    @Volatile private var alive = true

    init {
        codec.setCallback(object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(c: MediaCodec, i: Int) {}
            override fun onOutputBufferAvailable(c: MediaCodec, i: Int, info: MediaCodec.BufferInfo) = take(i, info)
            override fun onError(c: MediaCodec, e: MediaCodec.CodecException) { if (alive) broke() }
            override fun onOutputFormatChanged(c: MediaCodec, f: MediaFormat) {}
        }, handler)
        surface = try {
            configure(size, rate, bits, true)
        } catch (_: Exception) {
            // Some chips refuse one of the finer wishes. The plain ones work everywhere.
            codec.reset()
            configure(size, rate, bits, false)
        }
        codec.start()
    }

    private fun configure(size: Size, rate: Int, bits: Int, fine: Boolean): Surface {
        val f = MediaFormat.createVideoFormat(TYPE, size.width, size.height)
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        f.setInteger(MediaFormat.KEY_BIT_RATE, bits)
        f.setInteger(MediaFormat.KEY_FRAME_RATE, rate)
        // A picture that stands for itself costs a lot, so mostly they come when the PC asks for one.
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 10)
        if (fine) {
            f.setInteger(MediaFormat.KEY_PRIORITY, 0)
            f.setInteger(MediaFormat.KEY_LATENCY, 1)
            f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            f.setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
            f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            val steady = codec.codecInfo.getCapabilitiesForType(TYPE).encoderCapabilities
            if (steady.isBitrateModeSupported(CBR)) f.setInteger(MediaFormat.KEY_BITRATE_MODE, CBR)
        }
        codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        return codec.createInputSurface()
    }

    private fun take(i: Int, info: MediaCodec.BufferInfo) {
        if (!alive) return
        try {
            val b = codec.getOutputBuffer(i) ?: return
            b.position(info.offset)
            b.limit(info.offset + info.size)
            val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
            if (config) {
                words = ByteArray(info.size).also { b.get(it) }
            } else if (info.size > 0) {
                // The PC has to know size and colours before the first picture, so they go in front of each that stands for itself.
                val front = if (key && !describes(b, info.size)) words else NONE
                val all = ByteArray(CamLine.HEAD + front.size + info.size)
                front.copyInto(all, CamLine.HEAD)
                b.get(all, CamLine.HEAD + front.size, info.size)
                picture(all, key)
            }
        } catch (_: IllegalStateException) {
        } finally {
            try { codec.releaseOutputBuffer(i, false) } catch (_: IllegalStateException) { }
        }
    }

    /** Whether the piece begins with the description of the stream. */
    private fun describes(b: java.nio.ByteBuffer, size: Int): Boolean {
        for (i in 0 until minOf(size - 1, 40)) {
            val at = b.position() + i
            if (i >= 2 && b.get(at).toInt() == 1 && b.get(at - 1).toInt() == 0 && b.get(at - 2).toInt() == 0) {
                if (b.get(at + 1).toInt() and 31 == 7) return true
            }
        }
        return false
    }

    fun key() = tell(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
    fun bits(perSecond: Int) = tell(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, perSecond)
    private fun tell(what: String, value: Int) = try { codec.setParameters(Bundle().apply { putInt(what, value) }) } catch (_: IllegalStateException) { }

    fun close() {
        alive = false
        try { codec.stop() } catch (_: Exception) { }
        codec.release()
        surface.release()
    }

    companion object {
        const val TYPE = MediaFormat.MIMETYPE_VIDEO_AVC
        private const val CBR = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
        private val NONE = ByteArray(0)

        /** Whether this phone can compress pictures of that size as fast as they come. */
        fun can(size: Size, rate: Int) = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c ->
            c.isEncoder && TYPE in c.supportedTypes && c.getCapabilitiesForType(TYPE).videoCapabilities.areSizeAndRateSupported(size.width, size.height, rate.toDouble())
        }
    }
}
