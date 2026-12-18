package com.phoneagent.voice

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Turns a typed phrase into the sentencepiece tokens the keyword model expects (Viterbi over the model's pieces). */
object KwsTokenizer {
    private class Piece(val text: String, val score: Float, val type: Int)

    private var scores: Map<String, Float>? = null
    private var maxLen = 1
    private var minScore = 0f

    private fun load(bpe: File) {
        if (scores != null) return
        val data = bpe.readBytes()
        val out = HashMap<String, Float>()
        var pos = 0
        fun varint(): Long {
            var r = 0L; var shift = 0
            while (pos < data.size) {
                val b = data[pos++].toInt()
                r = r or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) break
                shift += 7
            }
            return r
        }
        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> pos += 8
                2 -> pos += varint().toInt()
                5 -> pos += 4
                else -> pos = data.size
            }
        }
        while (pos < data.size) {
            val tag = varint().toInt()
            val field = tag ushr 3
            val wire = tag and 7
            if (field == 1 && wire == 2) {
                val len = varint().toInt()
                val end = pos + len
                var text = ""; var score = 0f; var type = 1
                while (pos < end) {
                    val t = varint().toInt()
                    val f = t ushr 3
                    val w = t and 7
                    when {
                        f == 1 && w == 2 -> { val l = varint().toInt(); text = String(data, pos, l, Charsets.UTF_8); pos += l }
                        f == 2 && w == 5 -> { score = ByteBuffer.wrap(data, pos, 4).order(ByteOrder.LITTLE_ENDIAN).float; pos += 4 }
                        f == 3 && w == 0 -> type = varint().toInt()
                        else -> skip(w)
                    }
                }
                pos = end
                if (type == 1 || type == 4) out[text] = score
            } else skip(wire)
        }
        scores = out
        maxLen = out.keys.maxOfOrNull { it.length } ?: 1
        minScore = out.values.minOrNull() ?: 0f
    }

    /** Null when the phrase has no usable letters. Letters A-Z only; everything else is dropped. */
    fun tokens(bpe: File, phrase: String): String? {
        load(bpe)
        val sc = scores ?: return null
        val words = phrase.uppercase().replace(Regex("[^A-Z ]"), " ").split(" ").filter { it.isNotBlank() }
        if (words.isEmpty()) return null
        val s = "\u2581" + words.joinToString("\u2581")
        val n = s.length
        val best = FloatArray(n + 1) { Float.NEGATIVE_INFINITY }
        val from = IntArray(n + 1)
        best[0] = 0f
        for (i in 0 until n) {
            if (best[i] == Float.NEGATIVE_INFINITY) continue
            for (j in i + 1..minOf(n, i + maxLen)) {
                val p = s.substring(i, j)
                val v = sc[p] ?: (if (j == i + 1) minScore - 10f else continue)
                if (best[i] + v > best[j]) { best[j] = best[i] + v; from[j] = i }
            }
        }
        val out = ArrayList<String>()
        var k = n
        while (k > 0) { out.add(s.substring(from[k], k)); k = from[k] }
        return out.reversed().joinToString(" ")
    }
}

/**
 * Built-in offline wake word. Type any English words in Settings; no account, no download.
 * The small keyword model ships inside the app.
 */
class SherpaEngine(
    private val context: Context,
    private val phrases: List<String>,
    private val onWake: () -> Unit,
    private val onError: (String) -> Unit
) : WakeEngine {

    override val name = "Sherpa"
    private var spotter: KeywordSpotter? = null
    @Volatile private var running = false
    private var thread: Thread? = null

    private fun prepare(): File {
        val dir = File(context.filesDir, "kws").apply { mkdirs() }
        val marker = File(dir, ".copied-v1")
        if (!marker.exists()) {
            for (n in listOf("encoder.int8.onnx", "decoder.onnx", "joiner.int8.onnx", "tokens.txt", "bpe.model")) {
                context.assets.open("kws/$n").use { i -> File(dir, n).outputStream().use { o -> i.copyTo(o) } }
            }
            marker.writeText("ok")
        }
        return dir
    }

    override fun start() {
        stop()
        val dir = prepare()
        val lines = phrases.mapNotNull { p -> KwsTokenizer.tokens(File(dir, "bpe.model"), p)?.let { "$it :2.0 #0.25" } }
        require(lines.isNotEmpty()) { "Type a wake phrase using English letters" }
        File(dir, "keywords.txt").writeText(lines.joinToString("\n") + "\n")
        val sp = spotter ?: KeywordSpotter(
            null,
            KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = File(dir, "encoder.int8.onnx").absolutePath,
                        decoder = File(dir, "decoder.onnx").absolutePath,
                        joiner = File(dir, "joiner.int8.onnx").absolutePath
                    ),
                    tokens = File(dir, "tokens.txt").absolutePath,
                    modelType = "zipformer2",
                    numThreads = 1
                ),
                keywordsFile = File(dir, "keywords.txt").absolutePath,
                keywordsScore = 2.0f,
                keywordsThreshold = 0.25f
            )
        ).also { spotter = it }
        running = true
        thread = Thread { listen(sp) }.also { it.isDaemon = true; it.start() }
    }

    private fun listen(sp: KeywordSpotter) {
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate))
        }.getOrNull()
        if (min <= 0 || rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            running = false
            onError("Microphone is busy or unavailable")
            return
        }
        val stream = sp.createStream("")
        val buf = ShortArray(rate / 10)
        var fired = false
        try {
            rec.startRecording()
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) break
                val f = FloatArray(n) { buf[it] / 32768f }
                stream.acceptWaveform(f, rate)
                while (sp.isReady(stream)) {
                    sp.decode(stream)
                    if (sp.getResult(stream).keyword.isNotBlank()) {
                        sp.reset(stream)
                        fired = true
                        break
                    }
                }
                if (fired) break
            }
        } catch (e: Throwable) {
            onError("Wake word: ${e.message}")
        } finally {
            runCatching { rec.stop() }
            rec.release()
            stream.release()
        }
        running = false
        if (fired) onWake()
    }

    override fun stop() {
        running = false
        val t = thread
        if (t != null && t != Thread.currentThread()) runCatching { t.join(1000) }
        thread = null
    }

    override fun release() {
        stop()
        spotter?.release()
        spotter = null
    }
}
