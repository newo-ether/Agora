package com.newoether.agora.litert

import android.content.Context
import java.io.BufferedInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.PriorityQueue
import java.util.zip.GZIPInputStream

/**
 * Pure-Kotlin SentencePiece BPE tokenizer for Gemma / EmbeddingGemma models.
 *
 * Loads the 262k-piece Gemma SentencePiece ModelProto directly from the bundled
 * `tokenizers/litert_embedding_container_prefix.bin.gz` asset (Section 1: offset
 * 32768, length 4689072) or a standalone `tokenizers/gemma_sp.model.gz` asset.
 *
 * Matches Gemma's SentencePiece trainer/normalizer spec:
 * - model_type = BPE
 * - normalizer = identity, add_dummy_prefix = false, escape_whitespaces = true
 * - byte_fallback = true (`<0x00>` .. `<0xFF>`)
 * - bos_id = 2, eos_id = 1, pad_id = 0, unk_id = 3
 */
internal class GemmaSentencePieceTokenizer private constructor(
    private val pieceToId: HashMap<String, Int>,
    private val mergeScore: HashMap<String, Float>,
    private val byteTokenIds: IntArray,
    val bosId: Int,
    val eosId: Int,
    val padId: Int,
    val unkId: Int,
) {
    private class Node(
        var text: String,
        val pos: Int,
        var prev: Node? = null,
        var next: Node? = null,
        var alive: Boolean = true,
    )

    private class MergeCandidate(
        val left: Node,
        val right: Node,
        val score: Float,
        val leftLen: Int,
        val rightLen: Int,
    ) : Comparable<MergeCandidate> {
        override fun compareTo(other: MergeCandidate): Int {
            // Higher score first; tie-break by earlier position.
            val cmp = other.score.compareTo(this.score)
            return if (cmp != 0) cmp else this.left.pos.compareTo(other.left.pos)
        }
    }

    /**
     * Encodes [text] into a fixed-length [maxSeqLen] INT32 array suitable for
     * EmbeddingGemma LiteRT models (`embed_1024`: `[1, 1024]`).
     *
     * Returns `(tokenIds, activeLength)`.
     */
    fun encodePadded(
        text: String,
        maxSeqLen: Int,
        addBos: Boolean = true,
        addEos: Boolean = true,
    ): Pair<IntArray, Int> {
        val rawTokens = encode(text)
        val out = IntArray(maxSeqLen) { padId }
        var cursor = 0
        if (addBos && cursor < maxSeqLen) {
            out[cursor++] = bosId
        }
        val reserveEos = if (addEos) 1 else 0
        val contentLimit = (maxSeqLen - reserveEos).coerceAtLeast(cursor)
        val copyCount = minOf(rawTokens.size, contentLimit - cursor)
        for (i in 0 until copyCount) {
            out[cursor++] = rawTokens[i]
        }
        if (addEos && cursor < maxSeqLen) {
            out[cursor++] = eosId
        }
        return out to cursor
    }

    /** Encodes [text] into Gemma SentencePiece BPE token IDs (without BOS/EOS). */
    fun encode(text: String): IntArray {
        if (text.isEmpty()) return IntArray(0)

        // SentencePiece escape_whitespaces=true, add_dummy_prefix=false
        val normalized = text.replace(' ', '\u2581')

        // Build initial doubly-linked list of Unicode codepoints.
        var head: Node? = null
        var tail: Node? = null
        var i = 0
        var pos = 0
        val len = normalized.length
        while (i < len) {
            val cp = Character.codePointAt(normalized, i)
            val charCount = Character.charCount(cp)
            val piece = normalized.substring(i, i + charCount)
            val node = Node(piece, pos++)
            if (head == null) {
                head = node
                tail = node
            } else {
                tail!!.next = node
                node.prev = tail
                tail = node
            }
            i += charCount
        }

        val heap = PriorityQueue<MergeCandidate>()
        fun tryOffer(left: Node?, right: Node?) {
            if (left == null || right == null || !left.alive || !right.alive) return
            val merged = left.text + right.text
            val score = mergeScore[merged] ?: return
            heap.add(MergeCandidate(left, right, score, left.text.length, right.text.length))
        }

        var cur = head
        while (cur != null && cur.next != null) {
            tryOffer(cur, cur.next)
            cur = cur.next
        }

        while (heap.isNotEmpty()) {
            val cand = heap.poll() ?: break
            val left = cand.left
            val right = cand.right
            if (!left.alive || !right.alive || left.next !== right) continue
            if (left.text.length != cand.leftLen || right.text.length != cand.rightLen) continue

            left.text = left.text + right.text
            right.alive = false
            val after = right.next
            left.next = after
            if (after != null) {
                after.prev = left
            }
            tryOffer(left.prev, left)
            tryOffer(left, left.next)
        }

        val result = ArrayList<Int>(pos.coerceAtLeast(16))
        var node = head
        while (node != null) {
            val id = pieceToId[node.text]
            if (id != null) {
                result.add(id)
            } else {
                val utf8 = node.text.toByteArray(Charsets.UTF_8)
                for (b in utf8) {
                    val byteId = byteTokenIds[b.toInt() and 0xFF]
                    result.add(if (byteId >= 0) byteId else unkId)
                }
            }
            node = node.next
        }

        val arr = IntArray(result.size)
        for (idx in result.indices) {
            arr[idx] = result[idx]
        }
        return arr
    }

    companion object {
        private const val TAG = "GemmaSpTokenizer"
        private const val STANDALONE_ASSET = "tokenizers/gemma_sp.model.gz"
        private const val PREFIX_ASSET = "tokenizers/litert_embedding_container_prefix.bin.gz"
        private const val PREFIX_ASSET_RAW = "tokenizers/litert_embedding_container_prefix.bin"
        private const val SP_SECTION_OFFSET = 32768L
        private const val SP_SECTION_LENGTH = 4689072

        // SentencePiece ModelProto.SentencePiece.Type enum values
        private const val TYPE_NORMAL = 1
        private const val TYPE_USER_DEFINED = 4
        private const val TYPE_BYTE = 6

        @Volatile
        private var cached: GemmaSentencePieceTokenizer? = null

        fun getOrLoad(context: Context): GemmaSentencePieceTokenizer {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                val loaded = loadFromAssets(context)
                cached = loaded
                return loaded
            }
        }

        private fun loadFromAssets(context: Context): GemmaSentencePieceTokenizer {
            val startMs = System.currentTimeMillis()
            val modelBytes = readSpModelBytes(context)
            val tokenizer = parseModelProto(modelBytes)
            android.util.Log.i(
                TAG,
                "Loaded Gemma SentencePiece tokenizer (${tokenizer.pieceToId.size} pieces, " +
                    "bos=${tokenizer.bosId}, eos=${tokenizer.eosId}, pad=${tokenizer.padId}) " +
                    "in ${System.currentTimeMillis() - startMs} ms",
            )
            return tokenizer
        }

        private fun openMaybeGzip(stream: InputStream): InputStream {
            val buffered = BufferedInputStream(stream, 65536)
            buffered.mark(2)
            val b1 = buffered.read()
            val b2 = buffered.read()
            buffered.reset()
            return if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(buffered, 65536) else buffered
        }

        private fun readSpModelBytes(context: Context): ByteArray {
            val assets = context.assets
            // 1. Prefer standalone gemma_sp.model.gz if present.
            runCatching {
                assets.open(STANDALONE_ASSET).use { raw ->
                    openMaybeGzip(raw).use { it.readBytes() }
                }
            }.getOrNull()?.let { return it }

            // 2. Fall back to Section 1 of the bundled litert_embedding_container_prefix asset.
            val prefixStream = try {
                assets.open(PREFIX_ASSET_RAW)
            } catch (_: Exception) {
                assets.open(PREFIX_ASSET)
            }
            return prefixStream.use { raw ->
                openMaybeGzip(raw).use { stream ->
                    var toSkip = SP_SECTION_OFFSET
                    val skipBuf = ByteArray(16384)
                    while (toSkip > 0) {
                        val r = stream.read(skipBuf, 0, minOf(skipBuf.size.toLong(), toSkip).toInt())
                        if (r < 0) break
                        toSkip -= r
                    }
                    val out = ByteArray(SP_SECTION_LENGTH)
                    var readTotal = 0
                    while (readTotal < SP_SECTION_LENGTH) {
                        val r = stream.read(out, readTotal, SP_SECTION_LENGTH - readTotal)
                        if (r < 0) break
                        readTotal += r
                    }
                    if (readTotal == SP_SECTION_LENGTH) out else out.copyOf(readTotal)
                }
            }
        }

        private fun parseModelProto(data: ByteArray): GemmaSentencePieceTokenizer {
            val pieceToId = HashMap<String, Int>(262144)
            val mergeScore = HashMap<String, Float>(262144)
            val byteTokenIds = IntArray(256) { -1 }
            var unkId = 3
            var bosId = 2
            var eosId = 1
            var padId = 0

            var pos = 0
            val len = data.size
            var pieceIdx = 0

            fun readVarint(): Long {
                var result = 0L
                var shift = 0
                while (pos < len) {
                    val b = data[pos++].toInt() and 0xFF
                    result = result or ((b and 0x7F).toLong() shl shift)
                    if ((b and 0x80) == 0) return result
                    shift += 7
                }
                return result
            }

            while (pos < len) {
                val tag = readVarint()
                val fieldNum = (tag ushr 3).toInt()
                val wireType = (tag and 0x07L).toInt()
                when (wireType) {
                    0 -> readVarint()
                    1 -> pos += 8
                    5 -> pos += 4
                    2 -> {
                        val subLen = readVarint().toInt()
                        val subStart = pos
                        val subEnd = (subStart + subLen).coerceAtMost(len)
                        if (fieldNum == 1) {
                            // SentencePiece message: 1=piece (string), 2=score (float), 3=type (enum)
                            var p = subStart
                            var pieceStart = -1
                            var pieceLen = 0
                            var score = 0f
                            var type = TYPE_NORMAL
                            while (p < subEnd) {
                                var subTag = 0L
                                var sh = 0
                                while (p < subEnd) {
                                    val b = data[p++].toInt() and 0xFF
                                    subTag = subTag or ((b and 0x7F).toLong() shl sh)
                                    if ((b and 0x80) == 0) break
                                    sh += 7
                                }
                                val fn = (subTag ushr 3).toInt()
                                val wt = (subTag and 0x07L).toInt()
                                when (wt) {
                                    0 -> {
                                        var v = 0L
                                        var s2 = 0
                                        while (p < subEnd) {
                                            val b = data[p++].toInt() and 0xFF
                                            v = v or ((b and 0x7F).toLong() shl s2)
                                            if ((b and 0x80) == 0) break
                                            s2 += 7
                                        }
                                        if (fn == 3) type = v.toInt()
                                    }
                                    2 -> {
                                        var sl = 0
                                        var s2 = 0
                                        while (p < subEnd) {
                                            val b = data[p++].toInt() and 0xFF
                                            sl = sl or ((b and 0x7F) shl s2)
                                            if ((b and 0x80) == 0) break
                                            s2 += 7
                                        }
                                        if (fn == 1) {
                                            pieceStart = p
                                            pieceLen = sl
                                        }
                                        p += sl
                                    }
                                    5 -> {
                                        if (fn == 2 && p + 4 <= subEnd) {
                                            score = ByteBuffer.wrap(data, p, 4)
                                                .order(ByteOrder.LITTLE_ENDIAN)
                                                .float
                                        }
                                        p += 4
                                    }
                                    1 -> p += 8
                                    else -> p = subEnd
                                }
                            }
                            if (pieceStart >= 0 && pieceLen > 0) {
                                val str = String(data, pieceStart, pieceLen, Charsets.UTF_8)
                                when (type) {
                                    TYPE_NORMAL -> {
                                        pieceToId[str] = pieceIdx
                                        mergeScore[str] = score
                                    }
                                    TYPE_USER_DEFINED -> {
                                        // Keep printable/whitespace user-defined tokens (e.g. \n, \t)
                                        // for direct lookup without allowing BPE to merge into them.
                                        if (!str.startsWith("<unused")) {
                                            pieceToId.putIfAbsent(str, pieceIdx)
                                        }
                                    }
                                    TYPE_BYTE -> {
                                        // Format: "<0xXX>"
                                        if (str.length == 6 && str.startsWith("<0x") && str.endsWith(">")) {
                                            val byteVal = str.substring(3, 5).toIntOrNull(16)
                                            if (byteVal != null && byteVal in 0..255) {
                                                byteTokenIds[byteVal] = pieceIdx
                                            }
                                        }
                                    }
                                }
                            }
                            pieceIdx++
                        } else if (fieldNum == 2) {
                            // TrainerSpec: 40=unk_id, 41=bos_id, 42=eos_id, 43=pad_id
                            var p = subStart
                            while (p < subEnd) {
                                var subTag = 0L
                                var sh = 0
                                while (p < subEnd) {
                                    val b = data[p++].toInt() and 0xFF
                                    subTag = subTag or ((b and 0x7F).toLong() shl sh)
                                    if ((b and 0x80) == 0) break
                                    sh += 7
                                }
                                val fn = (subTag ushr 3).toInt()
                                val wt = (subTag and 0x07L).toInt()
                                when (wt) {
                                    0 -> {
                                        var v = 0L
                                        var s2 = 0
                                        while (p < subEnd) {
                                            val b = data[p++].toInt() and 0xFF
                                            v = v or ((b and 0x7F).toLong() shl s2)
                                            if ((b and 0x80) == 0) break
                                            s2 += 7
                                        }
                                        when (fn) {
                                            40 -> unkId = v.toInt()
                                            41 -> bosId = v.toInt()
                                            42 -> eosId = v.toInt()
                                            43 -> padId = v.toInt()
                                        }
                                    }
                                    2 -> {
                                        var sl = 0
                                        var s2 = 0
                                        while (p < subEnd) {
                                            val b = data[p++].toInt() and 0xFF
                                            sl = sl or ((b and 0x7F) shl s2)
                                            if ((b and 0x80) == 0) break
                                            s2 += 7
                                        }
                                        p += sl
                                    }
                                    5 -> p += 4
                                    1 -> p += 8
                                    else -> p = subEnd
                                }
                            }
                        }
                        pos = subEnd
                    }
                    else -> break
                }
            }

            return GemmaSentencePieceTokenizer(
                pieceToId = pieceToId,
                mergeScore = mergeScore,
                byteTokenIds = byteTokenIds,
                bosId = bosId,
                eosId = eosId,
                padId = padId,
                unkId = unkId,
            )
        }
    }
}
