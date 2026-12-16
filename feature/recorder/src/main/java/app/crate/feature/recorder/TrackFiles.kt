package app.crate.feature.recorder

import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest

/**
 * "Save as tracks": the files themselves. AIFF (with an ID3 tag inside, as Rekordbox and CDJs read
 * it), FLAC (with Vorbis comments and a picture block) and MP3 (an ID3 tag in front of the stream).
 * Plain Kotlin, so it can be tested and checked with desktop players' own tag readers.
 */

/** What goes inside each file. [cover] is a JPEG or PNG, or null. [bpm] 0 = not known. */
class TrackTags(
    val artist: String,
    val title: String,
    val album: String = "",
    val albumArtist: String = "",
    val year: Int = 0,
    val bpm: Double = 0.0,
    val comment: String = "",
    val cover: ByteArray? = null,
) {
    /** The BPM as a whole number, as the tag standards want it ("98"), or "" if not known. */
    val bpmText: String get() = if (bpm > 0) Math.round(bpm).toString() else ""
}

/** The three kinds of file. */
enum class TrackFormat(val label: String, val ending: String, val mime: String) {
    AIFF("AIFF", "aiff", "audio/aiff"),
    FLAC("FLAC", "flac", "audio/flac"),
    MP3("MP3 320k", "mp3", "audio/mpeg");

    companion object {
        fun parse(s: String?): TrackFormat = entries.firstOrNull { it.name == s } ?: AIFF
    }
}

/** Something that takes interleaved stereo floats (−1..1) and makes a file of them. */
interface TrackWriter : Closeable {
    fun write(stereo: FloatArray, frames: Int)
}

/** ID3 version 2.3 tags: the version Rekordbox, CDJs, Windows and iTunes all read. */
object Id3 {
    fun tag(t: TrackTags): ByteArray {
        val frames = java.io.ByteArrayOutputStream()
        fun add(id: String, body: ByteArray) {
            frames.write(id.toByteArray(Charsets.US_ASCII))
            frames.write(int32(body.size))
            frames.write(0); frames.write(0) // flags
            frames.write(body)
        }
        fun text(id: String, value: String) { if (value.isNotBlank()) add(id, encoded(value.trim())) }
        text("TPE1", t.artist)
        text("TIT2", t.title)
        text("TALB", t.album)
        text("TPE2", t.albumArtist)
        if (t.year in 1000..9999) text("TYER", t.year.toString())
        text("TBPM", t.bpmText)
        if (t.comment.isNotBlank()) {
            // Comment: encoding, language, empty short description, then the text.
            val latin = t.comment.all { it.code < 256 }
            val body = java.io.ByteArrayOutputStream()
            body.write(if (latin) 0 else 1)
            body.write("eng".toByteArray(Charsets.US_ASCII))
            if (latin) { body.write(0); body.write(t.comment.toByteArray(Charsets.ISO_8859_1)) }
            else { body.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0)); body.write(utf16(t.comment)) }
            add("COMM", body.toByteArray())
        }
        t.cover?.let { pic ->
            val body = java.io.ByteArrayOutputStream()
            body.write(0) // Latin-1 for the description
            body.write(Picture.mime(pic).toByteArray(Charsets.US_ASCII)); body.write(0)
            body.write(3) // front cover
            body.write(0) // no description
            body.write(pic)
            add("APIC", body.toByteArray())
        }
        val all = frames.toByteArray()
        val out = java.io.ByteArrayOutputStream()
        out.write("ID3".toByteArray(Charsets.US_ASCII))
        out.write(3); out.write(0) // version 2.3.0
        out.write(0) // no flags
        out.write(syncSafe(all.size))
        out.write(all)
        return out.toByteArray()
    }

    /** Latin-1 when every letter fits, otherwise UTF-16 with a byte-order mark. */
    private fun encoded(s: String): ByteArray =
        if (s.all { it.code < 256 }) byteArrayOf(0) + s.toByteArray(Charsets.ISO_8859_1)
        else byteArrayOf(1, 0xFF.toByte(), 0xFE.toByte()) + utf16(s)

    private fun utf16(s: String) = s.toByteArray(Charsets.UTF_16LE)

    private fun int32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    private fun syncSafe(v: Int) = byteArrayOf(
        ((v ushr 21) and 0x7F).toByte(), ((v ushr 14) and 0x7F).toByte(), ((v ushr 7) and 0x7F).toByte(), (v and 0x7F).toByte(),
    )
}

/** Small facts about a cover picture. */
object Picture {
    fun isPng(b: ByteArray) = b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte()
    fun isJpeg(b: ByteArray) = b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()
    fun mime(b: ByteArray) = if (isPng(b)) "image/png" else "image/jpeg"

    /** Width and height, or 0 × 0 if it can't tell. */
    fun size(b: ByteArray): Pair<Int, Int> {
        if (isPng(b) && b.size >= 24) {
            val bb = ByteBuffer.wrap(b)
            return bb.getInt(16) to bb.getInt(20)
        }
        if (isJpeg(b)) {
            var i = 2
            while (i + 9 < b.size) {
                if (b[i] != 0xFF.toByte()) { i++; continue }
                val marker = b[i + 1].toInt() and 0xFF
                val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
                if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                    val h = ((b[i + 5].toInt() and 0xFF) shl 8) or (b[i + 6].toInt() and 0xFF)
                    val w = ((b[i + 7].toInt() and 0xFF) shl 8) or (b[i + 8].toInt() and 0xFF)
                    return w to h
                }
                i += 2 + len
            }
        }
        return 0 to 0
    }
}

/**
 * AIFF, 24-bit, with an "ID3 " chunk at the end. The length must be known before starting ([frames]):
 * the header comes first. If fewer frames arrive, the rest is filled with silence so the file stays whole.
 */
class AiffWriter(private val out: OutputStream, private val sampleRate: Int, private val frames: Long, tags: TrackTags?) : TrackWriter {
    private val id3 = tags?.let { Id3.tag(it) }
    private var written = 0L
    private var buf = ByteArray(0)
    private var closed = false

    init {
        val data = frames * 6
        require(data + 1024 + (id3?.size ?: 0) < 0xFFFFFFF0L) { "Too long for one AIFF file" }
        val id3Chunk = id3?.let { 8L + it.size + (it.size and 1) } ?: 0L
        val formSize = 4 + (8 + 18) + (8 + 8 + data) + id3Chunk
        val h = ByteBuffer.allocate(12 + 26 + 16).order(ByteOrder.BIG_ENDIAN)
        h.put("FORM".toByteArray()); h.putInt(formSize.toInt()); h.put("AIFF".toByteArray())
        h.put("COMM".toByteArray()); h.putInt(18)
        h.putShort(2); h.putInt(frames.toInt()); h.putShort(24); h.put(extended(sampleRate))
        h.put("SSND".toByteArray()); h.putInt((8 + data).toInt()); h.putInt(0); h.putInt(0)
        out.write(h.array())
    }

    override fun write(stereo: FloatArray, frames: Int) {
        val n = minOf(frames.toLong(), this.frames - written).toInt()
        if (n <= 0) return
        if (buf.size < n * 6) buf = ByteArray(n * 6)
        var o = 0
        for (i in 0 until n * 2) {
            val v = Pcm.to24(stereo[i])
            buf[o++] = (v shr 16).toByte(); buf[o++] = (v shr 8).toByte(); buf[o++] = v.toByte()
        }
        out.write(buf, 0, o)
        written += n
    }

    override fun close() {
        if (closed) return
        closed = true
        val silence = FloatArray(8192)
        while (written < frames) write(silence, 4096)
        id3?.let {
            val h = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            h.put("ID3 ".toByteArray()); h.putInt(it.size)
            out.write(h.array()); out.write(it)
            if (it.size and 1 == 1) out.write(0)
        }
        out.flush()
    }

    companion object {
        /** A sample rate as AIFF's 80-bit floating point number. */
        fun extended(rate: Int): ByteArray {
            val e = 63 - java.lang.Long.numberOfLeadingZeros(rate.toLong())
            val mantissa = rate.toLong() shl (63 - e)
            val exp = 16383 + e
            return ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN).putShort(exp.toShort()).putLong(mantissa).array()
        }
    }
}

/** Turning floats into whole-number samples. */
object Pcm {
    fun to24(x: Float): Int = Math.round(x.coerceIn(-1f, 1f) * 8_388_607f)
}

/**
 * FLAC, 24-bit stereo, written straight to a file. Each block of 4096 frames tries the four ways of
 * storing two channels and the simple predictors, and keeps the smallest. Typically about 55–65% of
 * the AIFF's size. The header (length and checksum) is filled in at [close], so the channel must be
 * one that can be written at any place (a file, not a network stream).
 */
class FlacWriter(private val ch: FileChannel, private val sampleRate: Int, tags: TrackTags?) : TrackWriter {
    private val md5 = MessageDigest.getInstance("MD5")
    private val left = IntArray(BLOCK)
    private val right = IntArray(BLOCK)
    private var filled = 0
    private var frameNo = 0L
    private var total = 0L
    private var minFrame = Int.MAX_VALUE
    private var maxFrame = 0
    private val streamInfoAt: Long
    private var pos: Long
    private var closed = false
    private val bits = BitWriter()
    private val md5Buf = ByteArray(BLOCK * 6)

    init {
        val head = java.io.ByteArrayOutputStream()
        head.write("fLaC".toByteArray(Charsets.US_ASCII))
        val blocks = ArrayList<Pair<Int, ByteArray>>()
        blocks += 0 to ByteArray(34) // STREAMINFO, filled in at the end
        blocks += 4 to vorbisComment(tags)
        tags?.cover?.let { blocks += 6 to pictureBlock(it) }
        streamInfoAt = ch.position() + 4 + 4
        blocks.forEachIndexed { i, (type, body) ->
            val last = i == blocks.size - 1
            head.write((if (last) 0x80 else 0) or type)
            head.write(body.size ushr 16); head.write(body.size ushr 8); head.write(body.size)
            head.write(body)
        }
        val bytes = head.toByteArray()
        pos = ch.position()
        writeAt(ByteBuffer.wrap(bytes))
    }

    private fun writeAt(b: ByteBuffer) {
        while (b.hasRemaining()) pos += ch.write(b, pos)
    }

    override fun write(stereo: FloatArray, frames: Int) {
        var i = 0
        while (i < frames) {
            left[filled] = Pcm.to24(stereo[2 * i])
            right[filled] = Pcm.to24(stereo[2 * i + 1])
            filled++; i++
            if (filled == BLOCK) flushBlock()
        }
    }

    private fun flushBlock() {
        val n = filled
        if (n == 0) return
        // The checksum covers the samples as little-endian 24-bit, interleaved.
        var o = 0
        for (i in 0 until n) {
            for (v in intArrayOf(left[i], right[i])) { md5Buf[o++] = v.toByte(); md5Buf[o++] = (v shr 8).toByte(); md5Buf[o++] = (v shr 16).toByte() }
        }
        md5.update(md5Buf, 0, o)
        val frame = encodeFrame(n)
        minFrame = minOf(minFrame, frame.size); maxFrame = maxOf(maxFrame, frame.size)
        writeAt(ByteBuffer.wrap(frame))
        total += n
        frameNo++
        filled = 0
    }

    private fun encodeFrame(n: Int): ByteArray {
        // Pick the way to store the two channels: as they are, or with the difference between them.
        val side = IntArray(n) { left[it] - right[it] }
        val mid = IntArray(n) { (left[it] + right[it]) shr 1 }
        val l = left.copyOf(n); val r = right.copyOf(n)
        val cl = Sub.quick(l); val cr = Sub.quick(r); val cs = Sub.quick(side); val cm = Sub.quick(mid)
        val options = listOf(
            Triple(1, cl + cr, 0), // independent (channel assignment 0001)
            Triple(8, cl + cs, 1), // left + side
            Triple(9, cs + cr, 2), // side + right
            Triple(10, cm + cs, 3), // mid + side
        )
        val (assign, _, which) = options.minBy { it.second }
        val (a, aBits, b, bBits) = when (which) {
            0 -> Quad(l, 24, r, 24)
            1 -> Quad(l, 24, side, 25)
            2 -> Quad(side, 25, r, 24)
            else -> Quad(mid, 24, side, 25)
        }
        bits.reset()
        // Frame header.
        bits.put(0xFFF8, 16) // sync, fixed block size
        val sizeCode = if (n == BLOCK) 12 else 7
        bits.put(sizeCode, 4)
        val rateCode = when (sampleRate) { 44_100 -> 9; 48_000 -> 10; 96_000 -> 11; 88_200 -> 0; else -> 0 }
        bits.put(rateCode, 4)
        bits.put(assign, 4)
        bits.put(6, 3) // 24 bits a sample
        bits.put(0, 1)
        utf8(frameNo)
        if (sizeCode == 7) bits.put(n - 1, 16)
        bits.put(Crc.crc8(bits.bytes(), bits.byteCount()), 8)
        Sub.write(bits, a, aBits)
        Sub.write(bits, b, bBits)
        bits.align()
        val crc = Crc.crc16(bits.bytes(), bits.byteCount())
        bits.put(crc, 16)
        return bits.bytes().copyOf(bits.byteCount())
    }

    private data class Quad(val a: IntArray, val aBits: Int, val b: IntArray, val bBits: Int)

    private fun utf8(v: Long) {
        when {
            v < 0x80 -> bits.put(v.toInt(), 8)
            v < 0x800 -> { bits.put(0xC0 or (v shr 6).toInt(), 8); bits.put(0x80 or (v and 0x3F).toInt(), 8) }
            v < 0x10000 -> { bits.put(0xE0 or (v shr 12).toInt(), 8); cont(v, 2) }
            v < 0x200000 -> { bits.put(0xF0 or (v shr 18).toInt(), 8); cont(v, 3) }
            v < 0x4000000 -> { bits.put(0xF8 or (v shr 24).toInt(), 8); cont(v, 4) }
            else -> { bits.put(0xFC or (v shr 30).toInt(), 8); cont(v, 5) }
        }
    }

    private fun cont(v: Long, n: Int) { for (i in n - 1 downTo 0) bits.put(0x80 or ((v shr (6 * i)) and 0x3F).toInt(), 8) }

    override fun close() {
        if (closed) return
        closed = true
        flushBlock()
        val info = ByteBuffer.allocate(34).order(ByteOrder.BIG_ENDIAN)
        info.putShort(BLOCK.toShort()); info.putShort(BLOCK.toShort())
        val minF = if (minFrame == Int.MAX_VALUE) 0 else minFrame
        info.put((minF ushr 16).toByte()); info.put((minF ushr 8).toByte()); info.put(minF.toByte())
        info.put((maxFrame ushr 16).toByte()); info.put((maxFrame ushr 8).toByte()); info.put(maxFrame.toByte())
        // 20 bits rate, 3 bits channels − 1, 5 bits bits − 1, 36 bits total samples.
        val packed = (sampleRate.toLong() shl 44) or (1L shl 41) or (23L shl 36) or (total and 0xFFFFFFFFFL)
        info.putLong(packed)
        info.put(md5.digest())
        info.flip()
        var at = streamInfoAt
        while (info.hasRemaining()) at += ch.write(info, at)
        ch.force(false)
    }

    private fun vorbisComment(t: TrackTags?): ByteArray {
        val list = ArrayList<String>()
        if (t != null) {
            fun add(k: String, v: String) { if (v.isNotBlank()) list += "$k=${v.trim()}" }
            add("ARTIST", t.artist); add("TITLE", t.title); add("ALBUM", t.album); add("ALBUMARTIST", t.albumArtist)
            if (t.year in 1000..9999) add("DATE", t.year.toString())
            add("BPM", t.bpmText); add("COMMENT", t.comment)
        }
        val b = ByteBuffer.allocate(4096 + list.sumOf { it.toByteArray().size + 4 }).order(ByteOrder.LITTLE_ENDIAN)
        val vendor = "Crate".toByteArray()
        b.putInt(vendor.size); b.put(vendor)
        b.putInt(list.size)
        list.forEach { s -> val bytes = s.toByteArray(Charsets.UTF_8); b.putInt(bytes.size); b.put(bytes) }
        return b.array().copyOf(b.position())
    }

    private fun pictureBlock(pic: ByteArray): ByteArray {
        val mime = Picture.mime(pic).toByteArray(Charsets.US_ASCII)
        val (w, h) = Picture.size(pic)
        val b = ByteBuffer.allocate(32 + mime.size + pic.size).order(ByteOrder.BIG_ENDIAN)
        b.putInt(3) // front cover
        b.putInt(mime.size); b.put(mime)
        b.putInt(0) // no description
        b.putInt(w); b.putInt(h); b.putInt(24); b.putInt(0)
        b.putInt(pic.size); b.put(pic)
        return b.array()
    }

    companion object {
        const val BLOCK = 4096
    }

    /** One channel of one block: the cheapest of the fixed predictors (orders 0–4), or the samples as they are. */
    private object Sub {
        /** A quick estimate of the bits, to choose how to store the two channels (the order-2 predictor only). */
        fun quick(x: IntArray): Long {
            val order = minOf(2, x.size - 1)
            return Rice.plan(residual(x, order), order, x.size).bits
        }

        /** (order, estimated bits) of the cheapest predictor. */
        private fun best(x: IntArray): Pair<Int, Long> {
            var bestOrder = 0
            var bestBits = Long.MAX_VALUE
            for (order in 0..minOf(4, x.size - 1)) {
                val est = Rice.plan(residual(x, order), order, x.size).bits + order.toLong() * 25
                if (est < bestBits) { bestBits = est; bestOrder = order }
            }
            return bestOrder to bestBits
        }

        fun residual(x: IntArray, order: Int): IntArray {
            val n = x.size
            val out = IntArray(n - order)
            for (i in order until n) {
                out[i - order] = when (order) {
                    0 -> x[i]
                    1 -> x[i] - x[i - 1]
                    2 -> x[i] - 2 * x[i - 1] + x[i - 2]
                    3 -> x[i] - 3 * x[i - 1] + 3 * x[i - 2] - x[i - 3]
                    else -> x[i] - 4 * x[i - 1] + 6 * x[i - 2] - 4 * x[i - 3] + x[i - 4]
                }
            }
            return out
        }

        fun write(bw: BitWriter, x: IntArray, bps: Int) {
            val n = x.size
            if (x.all { it == x[0] }) {
                bw.put(0, 1); bw.put(0, 6); bw.put(0, 1) // CONSTANT
                bw.putSigned(x[0], bps)
                return
            }
            val (order, _) = best(x)
            val res = residual(x, order)
            val plan = Rice.plan(res, order, n)
            val verbatim = n.toLong() * bps
            if (plan.bits + order * bps >= verbatim) {
                bw.put(0, 1); bw.put(1, 6); bw.put(0, 1) // VERBATIM
                for (v in x) bw.putSigned(v, bps)
                return
            }
            bw.put(0, 1); bw.put(8 or order, 6); bw.put(0, 1) // FIXED, this order
            for (i in 0 until order) bw.putSigned(x[i], bps)
            Rice.write(bw, res, plan)
        }
    }

    /**
     * Rice coding of the leftovers, split into up to 2^8 parts, each with its own parameter (5-bit
     * parameters). The split and parameters are chosen from each part's sum, in one pass.
     */
    private object Rice {
        class Plan(val bits: Long, val p: Int, val params: IntArray, val lens: IntArray)

        private fun zig(v: Int): Long = if (v >= 0) 2L * v else -2L * v - 1

        /** Bits for [len] values adding up to [sum] with parameter k (close enough to choose by). */
        private fun bitsFor(sum: Long, len: Int, k: Int): Long = len.toLong() * (k + 1) + (sum shr k)

        private fun bestK(sum: Long, len: Int): Int {
            if (len == 0) return 0
            var best = 0
            var bestBits = Long.MAX_VALUE
            for (k in 0..30) {
                val b = bitsFor(sum, len, k)
                if (b < bestBits) { bestBits = b; best = k }
            }
            return best
        }

        fun plan(res: IntArray, order: Int, block: Int): Plan {
            // The deepest split this block allows (each part longer than the predictor's order).
            var maxP = 0
            while (maxP < 8 && block % (1 shl (maxP + 1)) == 0 && (block shr (maxP + 1)) > order) maxP++
            val parts = 1 shl maxP
            val size = block shr maxP
            val sums = LongArray(parts)
            val lens = IntArray(parts) { if (it == 0) size - order else size }
            var i = 0
            for (k in 0 until parts) {
                var s = 0L
                repeat(lens[k]) { s += zig(res[i++]) }
                sums[k] = s
            }
            var best: Plan? = null
            var curSums = sums
            var curLens = lens
            for (p in maxP downTo 0) {
                val params = IntArray(curSums.size) { bestK(curSums[it], curLens[it]) }
                var bits = 6L
                for (k in curSums.indices) bits += 5 + bitsFor(curSums[k], curLens[k], params[k])
                if (best == null || bits < best.bits) best = Plan(bits, p, params, curLens)
                if (p > 0) {
                    curSums = LongArray(curSums.size / 2) { curSums[2 * it] + curSums[2 * it + 1] }
                    curLens = IntArray(curLens.size / 2) { curLens[2 * it] + curLens[2 * it + 1] }
                }
            }
            return best!!
        }

        fun write(bw: BitWriter, res: IntArray, plan: Plan) {
            bw.put(1, 2) // Rice with 5-bit parameters
            bw.put(plan.p, 4)
            var i = 0
            for (k in plan.params.indices) {
                val param = plan.params[k]
                bw.put(param, 5)
                repeat(plan.lens[k]) {
                    val u = zig(res[i++])
                    bw.unary(u shr param)
                    if (param > 0) bw.putLong(u and ((1L shl param) - 1), param)
                }
            }
        }
    }

    /** Bits into bytes, most significant first. */
    class BitWriter {
        private var buf = ByteArray(1 shl 16)
        private var bytes = 0
        private var acc = 0L
        private var accBits = 0

        fun reset() { bytes = 0; acc = 0; accBits = 0 }
        fun bytes(): ByteArray { flushWhole(); return buf }
        /** Whole bytes written so far (call at a byte boundary). */
        fun byteCount(): Int { flushWhole(); return bytes }

        fun put(v: Int, n: Int) = putLong(v.toLong() and ((1L shl n) - 1), n)

        fun putSigned(v: Int, n: Int) = putLong(v.toLong() and ((1L shl n) - 1), n)

        fun putLong(v: Long, n: Int) {
            if (n > 32) { putLong(v ushr 32, n - 32); putLong(v and 0xFFFFFFFFL, 32); return }
            acc = (acc shl n) or (v and ((1L shl n) - 1))
            accBits += n
            flushWhole()
        }

        fun unary(q: Long) {
            var left = q
            while (left >= 32) { putLong(0, 32); left -= 32 }
            putLong(1, left.toInt() + 1)
        }

        fun align() { if (accBits % 8 != 0) putLong(0, 8 - accBits % 8) }

        private fun flushWhole() {
            while (accBits >= 8) {
                if (bytes == buf.size) buf = buf.copyOf(buf.size * 2)
                buf[bytes++] = (acc ushr (accBits - 8)).toByte()
                accBits -= 8
            }
            acc = acc and ((1L shl accBits) - 1)
        }
    }

    private object Crc {
        fun crc8(b: ByteArray, n: Int): Int {
            var c = 0
            for (i in 0 until n) {
                c = c xor (b[i].toInt() and 0xFF)
                repeat(8) { c = if (c and 0x80 != 0) ((c shl 1) xor 0x07) and 0xFF else (c shl 1) and 0xFF }
            }
            return c
        }

        fun crc16(b: ByteArray, n: Int): Int {
            var c = 0
            for (i in 0 until n) {
                c = c xor ((b[i].toInt() and 0xFF) shl 8)
                repeat(8) { c = if (c and 0x8000 != 0) ((c shl 1) xor 0x8005) and 0xFFFF else (c shl 1) and 0xFFFF }
            }
            return c
        }
    }
}

/** MP3: the ID3 tag first, then LAME's stream (320 kbps). */
class Mp3TrackWriter(private val out: OutputStream, sampleRate: Int, tags: TrackTags?) : TrackWriter {
    private val mp3: Mp3Writer

    init {
        tags?.let { out.write(Id3.tag(it)) }
        mp3 = Mp3Writer(out, sampleRate)
    }

    override fun write(stereo: FloatArray, frames: Int) = mp3.write(stereo, frames)
    override fun close() = mp3.close()
}

/** An error for a file that couldn't be made. */
class TrackFileError(message: String) : IOException(message)
