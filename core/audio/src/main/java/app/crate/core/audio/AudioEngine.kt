package app.crate.core.audio

import kotlin.math.log10

/** Kotlin side of the C++ audio engine (core/audio/src/main/cpp/engine.cpp). */
object AudioEngine {
    const val MEMORY_SECONDS = 30

    init {
        System.loadLibrary("crate_audio")
    }

    @Volatile private var started = false

    /** The last round-trip delay measured with the gear test, for the gear panel and bug reports. */
    @Volatile var lastRoundTrip: RoundTrip? = null

    /** Sets up the 30-second audio memory used by bug reports. Safe to call more than once. */
    @Synchronized
    fun start(sampleRate: Int = 48_000, channels: Int = 2) {
        if (started) return
        nativeInit(sampleRate, channels, MEMORY_SECONDS)
        started = true
    }

    /** Opens a short silent output stream to read the audio settings. Takes about 0.3 s: call off the main thread. */
    fun probe(): Probe {
        val r = nativeProbe()
        return Probe(
            ok = r[0] == 1.0,
            sampleRate = r[1].toInt(),
            framesPerBurst = r[2].toInt(),
            bufferSize = r[3].toInt(),
            bufferCapacity = r[4].toInt(),
            outputDelayMs = r[5].takeIf { it >= 0 },
            api = if (r[6] == 2.0) "AAudio" else "OpenSL ES",
            exclusive = r[7] == 1.0,
            lowLatency = r[8] == 1.0,
            deviceId = r[9].toInt(),
            errorCode = r[10].toInt(),
        )
    }

    /** The last 30 seconds of audio, oldest first (silence until an input runs). */
    fun lastAudio(): AudioClip {
        start()
        val format = nativeRingFormat()
        return AudioClip(sampleRate = format[0], channels = format[1], samples = nativeSnapshot())
    }

    // ---- Running streams (gear tests) ----

    /**
     * Starts the output, and the input if [withInput]. Device ids come from Android's AudioManager;
     * 0 means "Android chooses". Returns null when running, else a reason. Call off the main thread.
     */
    fun startStreams(inputDeviceId: Int, outputDeviceId: Int, withInput: Boolean): String? {
        start()
        return nativeStart(inputDeviceId, outputDeviceId, withInput).ifEmpty { null }
    }

    fun stopStreams() = nativeStop()

    /** Current state. Peaks are the loudest since the last call. */
    fun status(): Status {
        val s = nativeStatus()
        return Status(
            running = s[0] == 1.0,
            inputRunning = s[1] == 1.0,
            sampleRate = s[2].toInt(),
            framesPerBurst = s[3].toInt(),
            bufferSize = s[4].toInt(),
            peakLeft = s[5].toFloat(),
            peakRight = s[6].toFloat(),
            outputDelayMs = s[7].takeIf { it >= 0 },
            inputDelayMs = s[8].takeIf { it >= 0 },
            glitches = s[9].toInt(),
            delayTestState = s[10].toInt(),
            padHits = s[11].toInt(),
            padAverageMs = s[12],
            padMaxMs = s[13],
            disconnected = s[14] == 1.0,
            inputChannels = s[15].toInt(),
            outputDeviceId = s[16].toInt(),
            inputDeviceId = s[17].toInt(),
            exclusive = s[18] == 1.0,
            recordingDropped = s[19].toLong(),
            inputGapFrames = s[20].toLong(),
            pushHits = s[21].toInt(),
            pushAverageMs = s[22],
            pushMaxMs = s[23],
            padsNotCounted = s[24].toInt(),
        )
    }

    /** Plays 8 short noise bursts and listens for them. Needs the input running. */
    fun startDelayTest(): Boolean = nativeStartLatencyTest()

    /** Call once [Status.delayTestState] is 2. Takes a moment: call off the main thread. */
    fun analyseDelayTest(): RoundTrip {
        val r = nativeAnalyseLatency()
        return RoundTrip(
            found = r[0].toInt(),
            of = 8,
            medianMs = r[1],
            minMs = r[2],
            maxMs = r[3],
            inputPeak = r[4].toFloat(),
            strength = r[5],
            flipped = r[6] == 1.0,
        ).also { if (it.found > 0) lastRoundTrip = it }
    }

    /**
     * Plays pad sound [pad] (0 kick, 1 snare, 2 hat, 3 rim). [eventTimeNanos] is when the hit
     * happened, on the System.nanoTime() clock (MotionEvent and MIDI timestamps both use it).
     * Timing is kept separately for the screen and for Push 2.
     */
    fun padHit(pad: Int, eventTimeNanos: Long, velocity: Float = 1f, fromPush: Boolean = false) =
        nativePadHit(pad, eventTimeNanos, velocity, if (fromPush) 1 else 0)
    fun resetPadStats() = nativeResetPadStats()

    /**
     * The Sampler's part of the engine: one stereo sample at 48 kHz, cut into up to 64 slices,
     * one per pad. The streams must be running (startStreams, input not needed) to hear it.
     */
    object Sampler {
        const val PADS = 64
        // Pad settings, in this order (shared with engine.cpp):
        const val PITCH = 0    // semitones
        const val VOLUME = 1   // 0..2, 1 = as it is
        const val PAN = 2      // -1 left .. 1 right
        const val REVERSE = 3  // 0/1
        const val ATTACK = 4   // ms
        const val RELEASE = 5  // ms
        const val FILTER = 6   // -1 low-pass .. 0 off .. 1 high-pass
        const val MODE = 7     // 0 one-shot, 1 hold, 2 loop
        const val CHOKE = 8    // 0 none, 1..4
        const val SYNTH = 9    // 0 the slice; 1 bass, 2 keys, 3 pad, 4 pluck, 5 808, 6 organ, 7 brass, 8 strings, 9 lead, 10 bell (synth.h)
        const val TONE = 10    // synth: -1 darker .. 0 as designed .. 1 brighter
        const val CHARACTER = 11 // synth: 0 clean .. 1 rich
        const val PARAMS = 12

        /** Interleaved stereo, 48 kHz. Stops anything playing. Copies the data: call off the main thread. */
        fun load(stereo: FloatArray, frames: Int) = AudioEngine.nativeSamplerLoad(stereo, frames)
        /** Slice i ([starts] to [ends], in frames) goes on pad i. */
        fun slices(starts: IntArray, ends: IntArray) = AudioEngine.nativeSamplerSlices(starts, ends)
        fun pad(pad: Int, params: FloatArray) = AudioEngine.nativeSamplerPad(pad, params)
        fun hit(pad: Int, eventTimeNanos: Long, velocity: Float = 1f, fromPush: Boolean = false) =
            AudioEngine.nativeSamplerHit(pad, eventTimeNanos, velocity, if (fromPush) 1 else 0)
        /** Finger off: hold and loop pads fade out. */
        fun release(pad: Int) = AudioEngine.nativeSamplerRelease(pad)
        fun stopAll() = AudioEngine.nativeSamplerStopAll()

        /** Note ids run 0–255; one id per key held, so the same note can be let go later. */
        const val NOTES = 256

        /** Note mode: plays [pad]'s slice [semitones] up or down until [noteOff] (several at once is fine). */
        fun note(id: Int, pad: Int, semitones: Float, eventTimeNanos: Long, velocity: Float = 1f, fromPush: Boolean = false) =
            AudioEngine.nativeSamplerNote(id, pad, semitones, velocity, eventTimeNanos, if (fromPush) 1 else 0)
        fun noteOff(id: Int) = AudioEngine.nativeSamplerNoteOff(id)

        fun status(): State {
            val s = AudioEngine.nativeSamplerStatus()
            return State((s[0].toLong() and 0xFFFFFFFFL) or (s[1].toLong() shl 32), s[2].toInt(), s[3].toLong(), s[4].toInt())
        }

        /** [playing]: bit n set while pad n sounds. [lastPad] was started last; [lastFrame] is where it is now (-1 if stopped). */
        data class State(val playing: Long, val lastPad: Int, val lastFrame: Long, val voices: Int) {
            fun isPlaying(pad: Int) = (playing and (1L shl pad)) != 0L
        }
    }

    fun recordStart() = nativeRecordStart()
    fun recordStop() = nativeRecordStop()
    /** Interleaved stereo floats. Returns how many samples were filled. */
    fun recordRead(buffer: FloatArray): Int = nativeRecordRead(buffer)

    data class Probe(
        val ok: Boolean,
        val sampleRate: Int,
        val framesPerBurst: Int,
        val bufferSize: Int,
        val bufferCapacity: Int,
        val outputDelayMs: Double?,
        val api: String,
        val exclusive: Boolean,
        val lowLatency: Boolean,
        val deviceId: Int,
        val errorCode: Int,
    )

    data class Status(
        val running: Boolean,
        val inputRunning: Boolean,
        val sampleRate: Int,
        val framesPerBurst: Int,
        val bufferSize: Int,
        val peakLeft: Float,
        val peakRight: Float,
        val outputDelayMs: Double?,
        val inputDelayMs: Double?,
        val glitches: Int,
        val delayTestState: Int,
        val padHits: Int,
        val padAverageMs: Double,
        val padMaxMs: Double,
        val disconnected: Boolean,
        val inputChannels: Int,
        val outputDeviceId: Int,
        val inputDeviceId: Int,
        val exclusive: Boolean,
        val recordingDropped: Long,
        val inputGapFrames: Long,
        val pushHits: Int,
        val pushAverageMs: Double,
        val pushMaxMs: Double,
        val padsNotCounted: Int,
    )

    data class RoundTrip(
        val found: Int,
        val of: Int,
        val medianMs: Double,
        val minMs: Double,
        val maxMs: Double,
        val inputPeak: Float,
        val strength: Double,
        val flipped: Boolean,
    ) {
        fun describe(): String = if (found == 0) {
            "Didn't hear the test sounds (loudest input ${dbText(inputPeak)}). Check the cables and that the channel is up."
        } else {
            "%.1f ms (heard %d of %d, spread %.1f–%.1f ms, match %.0f%%%s)".format(
                medianMs, found, of, minMs, maxMs, strength * 100, if (flipped) ", polarity flipped" else "",
            )
        }
    }

    fun dbText(peak: Float): String = if (peak <= 0.00001f) "silent" else "%.1f dB".format(20 * log10(peak.toDouble()))

    private external fun nativeInit(sampleRate: Int, channels: Int, seconds: Int)
    private external fun nativeProbe(): DoubleArray
    private external fun nativeRingFormat(): IntArray
    private external fun nativeSnapshot(): ShortArray
    private external fun nativeStart(inputDevice: Int, outputDevice: Int, withInput: Boolean): String
    private external fun nativeStop()
    private external fun nativeStatus(): DoubleArray
    private external fun nativeStartLatencyTest(): Boolean
    private external fun nativeAnalyseLatency(): DoubleArray
    private external fun nativePadHit(pad: Int, eventNanos: Long, velocity: Float, source: Int)
    private external fun nativeResetPadStats()
    private external fun nativeSamplerLoad(stereo: FloatArray, frames: Int)
    private external fun nativeSamplerSlices(starts: IntArray, ends: IntArray)
    private external fun nativeSamplerPad(pad: Int, params: FloatArray)
    private external fun nativeSamplerHit(pad: Int, eventNanos: Long, velocity: Float, source: Int)
    private external fun nativeSamplerRelease(pad: Int)
    private external fun nativeSamplerStopAll()
    private external fun nativeSamplerStatus(): DoubleArray
    private external fun nativeSamplerNote(id: Int, pad: Int, semis: Float, velocity: Float, eventNanos: Long, source: Int)
    private external fun nativeSamplerNoteOff(id: Int)
    private external fun nativeRecordStart()
    private external fun nativeRecordStop()
    private external fun nativeRecordRead(buffer: FloatArray): Int
}

/** Interleaved 16-bit audio. */
class AudioClip(val sampleRate: Int, val channels: Int, val samples: ShortArray)
