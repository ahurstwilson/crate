package app.crate.core.audio

/** Kotlin side of the C++ audio engine (core/audio/src/main/cpp/engine.cpp). */
object AudioEngine {
    const val MEMORY_SECONDS = 30

    init {
        System.loadLibrary("crate_audio")
    }

    @Volatile private var started = false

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

    private external fun nativeInit(sampleRate: Int, channels: Int, seconds: Int)
    private external fun nativeProbe(): DoubleArray
    private external fun nativeRingFormat(): IntArray
    private external fun nativeSnapshot(): ShortArray
}

/** Interleaved 16-bit audio. */
class AudioClip(val sampleRate: Int, val channels: Int, val samples: ShortArray)
