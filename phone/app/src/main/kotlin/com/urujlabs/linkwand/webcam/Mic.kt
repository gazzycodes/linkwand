package com.urujlabs.linkwand.webcam

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.AudioTimestamp
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import com.urujlabs.linkwand.link.CamLine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * The phone's microphone while it is on, in pieces of 20 ms. Muted means closed: Android's own green dot goes out, and
 * nothing is recorded that could be sent.
 *
 * [calm] has the phone take out noise and even out loud and quiet, as in a phone call. Without it the sound is as it
 * is.
 */
@SuppressLint("MissingPermission")
class Mic(
    private val calm: Boolean,
    private val h: Handler,
    private val piece: (ByteArray, Long) -> Unit,
    private val news: (Trouble) -> Unit,
) {
    enum class Trouble {
        NONE,
        TAKEN,
        BROKEN,
    }

    /** How loud it is now, from 0 to 1. */
    @Volatile
    var level = 0f
        private set

    @Volatile private var going = true
    private val record = open()
    private val helpers = if (calm) helpers(record.audioSessionId) else emptyList()

    /** Another app can take the microphone away. Android then hands this one silence. */
    private val watch =
        object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(all: List<AudioRecordingConfiguration>) {
                val mine = all.firstOrNull { it.clientAudioSessionId == record.audioSessionId } ?: return
                if (going) news(if (mine.isClientSilenced) Trouble.TAKEN else Trouble.NONE)
            }
        }

    init {
        record.registerAudioRecordingCallback({ h.post(it) }, watch)
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record.release()
            throw IllegalStateException("The microphone isn't free")
        }
        Thread({ listen() }, "microphone").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun open(): AudioRecord {
        // The camera's own source picks the microphone on the side of the lens, where the phone knows it.
        val source = if (calm) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.CAMCORDER
        val least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r =
            AudioRecord(
                source,
                RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(least, PIECE * 4),
            )
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            r.release()
            throw IllegalStateException("This phone's microphone can't be used")
        }
        return r
    }

    private fun helpers(session: Int) =
        listOfNotNull(
                if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(session) else null,
                if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(session) else null,
            )
            .onEach { it.enabled = true }

    private fun listen() {
        var frames = 0L
        while (going) {
            val bytes = ByteArray(CamLine.HEAD + PIECE)
            val n = record.read(bytes, CamLine.HEAD, PIECE)
            if (n < PIECE) {
                if (going) h.post { news(Trouble.BROKEN) }
                break
            }
            level = maxOf(loudness(bytes), level * 0.8f)
            piece(bytes, taken(frames))
            frames += SAMPLES
        }
        record.unregisterAudioRecordingCallback(watch)
        for (one in helpers) one.release()
        try {
            record.stop()
        } catch (_: IllegalStateException) {}
        record.release()
        Log.i("linkwand", "microphone closed")
    }

    private val stamp = AudioTimestamp()

    /** When this piece began, by the clock that the camera's pictures go by. */
    private fun taken(frame: Long): Long {
        val known = record.getTimestamp(stamp, AudioTimestamp.TIMEBASE_BOOTTIME) == AudioRecord.SUCCESS
        val now = SystemClock.elapsedRealtime()
        val at = if (known) stamp.nanoTime / 1_000_000 + (frame - stamp.framePosition) * 1000 / RATE else 0
        // Some phones answer nonsense here. Then it began just before it came.
        return if (abs(now - at) < 1000) at else now - 20
    }

    private fun loudness(bytes: ByteArray): Float {
        val all = ByteBuffer.wrap(bytes, CamLine.HEAD, PIECE).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        var most = 0
        while (all.hasRemaining()) most = maxOf(most, abs(all.get().toInt()))
        return most / 32768f
    }

    /** From here on nothing more is sent. The microphone itself closes within one piece. */
    fun close() {
        going = false
    }

    private companion object {
        /** The PC counts on the same in `pc/cam/src/mic.rs`. */
        const val RATE = 48_000
        const val SAMPLES = RATE / 50
        const val PIECE = SAMPLES * 2
    }
}
