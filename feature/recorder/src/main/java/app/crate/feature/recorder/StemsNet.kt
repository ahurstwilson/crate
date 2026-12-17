package app.crate.feature.recorder

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * The stems network (htdemucs.onnx) run by ONNX Runtime on the phone's processor.
 * [threads] is how many of the phone's cores it uses. The buffers are made once and reused,
 * so a long track doesn't fill the memory.
 */
class StemsNet(modelPath: String, threads: Int) : StemsCore.Net, AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private fun direct(n: Int): FloatBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val mixBuf = direct(2 * StemsCore.SEG)
    private val specBuf = direct(StemsCore.SPEC_SIZE)
    private val specOutBuf = direct(StemsCore.SPEC_OUT_SIZE)
    private val waveOutBuf = direct(StemsCore.WAVE_OUT_SIZE)
    private val mixT: OnnxTensor
    private val specT: OnnxTensor
    private val specOutT: OnnxTensor
    private val waveOutT: OnnxTensor

    init {
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        session = env.createSession(modelPath, opts)
        val seg = StemsCore.SEG.toLong()
        val f = StemsCore.FRAMES.toLong()
        val b = StemsCore.BINS.toLong()
        mixT = OnnxTensor.createTensor(env, mixBuf, longArrayOf(1, 2, seg))
        specT = OnnxTensor.createTensor(env, specBuf, longArrayOf(1, 4, b, f))
        specOutT = OnnxTensor.createTensor(env, specOutBuf, longArrayOf(1, 4, 4, b, f))
        waveOutT = OnnxTensor.createTensor(env, waveOutBuf, longArrayOf(1, 4, 2, seg))
    }

    override fun run(mix: FloatArray, spec: FloatArray, specOut: FloatArray, waveOut: FloatArray) {
        mixBuf.clear(); mixBuf.put(mix)
        specBuf.clear(); specBuf.put(spec)
        // The answers are written straight into our own buffers ("pinned" outputs).
        session.run(mapOf("mix" to mixT, "spec" to specT), mapOf("spec_out" to specOutT, "wave_out" to waveOutT)).close()
        specOutBuf.clear(); specOutBuf.get(specOut)
        waveOutBuf.clear(); waveOutBuf.get(waveOut)
    }

    override fun close() {
        listOf(mixT, specT, specOutT, waveOutT).forEach { runCatching { it.close() } }
        runCatching { session.close() }
    }
}
