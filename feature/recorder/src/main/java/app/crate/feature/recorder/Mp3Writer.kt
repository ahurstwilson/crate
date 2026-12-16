package app.crate.feature.recorder

import de.sciss.jump3r.mp3.BRHist
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.GetAudio
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Parse
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import java.io.Closeable
import java.io.OutputStream

/**
 * Writes MP3s (320 kbps, stereo) with LAME, in its Java version, so nothing extra is needed on the
 * phone. Feed it interleaved stereo floats; [close] finishes the file. Plain Kotlin, so it can be tested.
 */
class Mp3Writer(private val out: OutputStream, sampleRate: Int, kbps: Int = 320) : Closeable {
    private val lame = Lame()
    private val gfp: LameGlobalFlags
    private var left = IntArray(0)
    private var right = IntArray(0)
    private var buf = ByteArray(0)
    private var closed = false

    init {
        // The same wiring as jump3r's own LameEncoder (which needs javax.sound, not on Android).
        val gaud = GetAudio(); val ga = GainAnalysis(); val bs = BitStream(); val p = Presets(); val qupvt = QuantizePVT()
        val qu = Quantize(); val vbr = VBRTag(); val ver = Version(); val id3 = ID3Tag(); val rv = Reservoir(); val tak = Takehiro()
        val parse = Parse(); val mpg = MPGLib(); val intf = Interface(); val common = Common()
        @Suppress("UNUSED_VARIABLE") val hist = BRHist()
        lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        p.setModules(lame)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, lame.enc.psy)
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(lame, bs, ver)
        gaud.setModules(parse, mpg)
        parse.setModules(ver, id3, p)
        mpg.setModules(intf, common)
        intf.setModules(vbr, common)
        gfp = lame.lame_init()
        gfp.num_channels = 2
        gfp.in_samplerate = sampleRate
        gfp.out_samplerate = sampleRate
        gfp.mode = MPEGMode.JOINT_STEREO
        gfp.brate = kbps
        gfp.quality = 5 // LAME's usual: good, and not slow
        id3.id3tag_init(gfp)
        gfp.write_id3tag_automatic = false
        gfp.bWriteVbrTag = false // a plain CBR stream: no header to go back and fix
        val rc = lame.lame_init_params(gfp)
        require(rc >= 0) { "The MP3 encoder couldn't start ($rc)" }
    }

    /** [frames] frames of interleaved stereo, −1..1. */
    fun write(stereo: FloatArray, frames: Int) {
        if (left.size < frames) { left = IntArray(frames); right = IntArray(frames) }
        val need = (1.25 * frames + 7200).toInt()
        if (buf.size < need) buf = ByteArray(need)
        for (i in 0 until frames) {
            left[i] = toInt(stereo[2 * i]); right[i] = toInt(stereo[2 * i + 1])
        }
        val n = lame.lame_encode_buffer_int(gfp, left, right, frames, buf, 0, buf.size)
        if (n < 0) throw java.io.IOException("MP3 encoding failed ($n)")
        out.write(buf, 0, n)
    }

    private fun toInt(x: Float): Int = (x.coerceIn(-1f, 1f) * 2_147_483_000.0).toInt()

    override fun close() {
        if (closed) return
        closed = true
        if (buf.size < 7200) buf = ByteArray(7200)
        val n = lame.lame_encode_flush(gfp, buf, 0, buf.size)
        if (n > 0) out.write(buf, 0, n)
        lame.lame_close(gfp)
        out.flush()
    }
}
