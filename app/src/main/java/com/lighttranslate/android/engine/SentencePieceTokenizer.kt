package com.lighttranslate.android.engine

import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer

/**
 * Zero-dependency pure-Kotlin SentencePiece Unigram tokenizer + MarianMT vocab mapper.
 * Directly reads standard SentencePiece `.spm` protobuf files and HuggingFace `vocab.json`.
 */
class SentencePieceTokenizer private constructor(
    private val pieceScores: HashMap<String, Float>,
    private val maxPieceLen: Int,
    private val minScore: Float,
    private val tokenToId: HashMap<String, Int>,
    private val idToToken: Array<String?>,
    val unkId: Int,
    val eosId: Int,
    val padId: Int,
) {

    fun encodeToPieces(text: String): List<String> {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
            .trim()
            .replace(Regex("\\s+"), " ")
        if (normalized.isEmpty()) return emptyList()

        val s = "\u2581" + normalized.replace(' ', '\u2581')
        val n = s.length
        val best = DoubleArray(n + 1) { NEG_INF }
        val prev = IntArray(n + 1)
        best[0] = 0.0

        for (i in 0 until n) {
            val baseScore = best[i]
            if (baseScore <= NEG_INF_CHECK) continue

            val limit = minOf(n, i + maxPieceLen)
            for (end in (i + 1)..limit) {
                val sub = s.substring(i, end)
                val sc = pieceScores[sub]
                if (sc != null) {
                    val cand = baseScore + sc
                    if (cand > best[end]) {
                        best[end] = cand
                        prev[end] = i
                    }
                }
            }
            // Fallback for unknown character
            if (best[i + 1] <= NEG_INF_CHECK) {
                best[i + 1] = baseScore + minScore
                prev[i + 1] = i
            }
        }

        val out = ArrayList<String>(n / 2 + 2)
        var cur = n
        while (cur > 0) {
            val p = prev[cur]
            out.add(s.substring(p, cur))
            cur = p
        }
        out.reverse()
        return out
    }

    fun encode(text: String, maxTokens: Int = 512): LongArray {
        val pieces = encodeToPieces(text)
        val cap = minOf(pieces.size, maxTokens - 1)
        val ids = LongArray(cap + 1)
        for (i in 0 until cap) {
            ids[i] = (tokenToId[pieces[i]] ?: unkId).toLong()
        }
        ids[cap] = eosId.toLong()
        return ids
    }

    fun decode(tokenIds: List<Int>): String {
        val sb = StringBuilder(tokenIds.size * 4)
        for (id in tokenIds) {
            if (id == eosId || id == padId || id == unkId) continue
            val tok = if (id in idToToken.indices) idToToken[id] else null
            if (tok != null && tok != "<pad>" && tok != "</s>" && tok != "<s>" && tok != "<unk>") {
                sb.append(tok)
            }
        }
        return sb.toString()
            .replace('\u2581', ' ')
            .replace(Regex(" {2,}"), " ")
            .trim()
    }

    companion object {
        private const val NEG_INF = -1e18
        private const val NEG_INF_CHECK = -1e17

        fun load(spmFile: File, vocabFile: File, eosId: Int, padId: Int): SentencePieceTokenizer {
            val spmBytes = spmFile.readBytes()
            val vocabJson = JSONObject(vocabFile.readText(Charsets.UTF_8))
            return fromBytesAndJson(spmBytes, vocabJson, eosId, padId)
        }

        fun fromBytesAndJson(
            spmBytes: ByteArray,
            vocabJson: JSONObject,
            eosId: Int,
            padId: Int,
        ): SentencePieceTokenizer {
            val pieceScores = HashMap<String, Float>(40000)
            var maxLen = 1
            var lowest = 0f

            // Parse SentencePiece ModelProto wire format (Field 1 = repeated SentencePiece)
            var pos = 0
            val len = spmBytes.size
            while (pos < len) {
                val tagRes = readVarint(spmBytes, pos)
                val tag = tagRes.value
                pos = tagRes.nextPos
                val fieldNum = (tag ushr 3).toInt()
                val wireType = (tag and 7L).toInt()

                when (wireType) {
                    2 -> { // Length-delimited
                        val lenRes = readVarint(spmBytes, pos)
                        val subLen = lenRes.value.toInt()
                        pos = lenRes.nextPos
                        val subEnd = pos + subLen
                        if (fieldNum == 1 && subEnd <= len) {
                            var pieceStr = ""
                            var pieceScore = 0f
                            var pieceType = 1
                            var spos = pos
                            while (spos < subEnd) {
                                val stagRes = readVarint(spmBytes, spos)
                                val stag = stagRes.value
                                spos = stagRes.nextPos
                                val sf = (stag ushr 3).toInt()
                                val sw = (stag and 7L).toInt()
                                when (sw) {
                                    2 -> {
                                        val slRes = readVarint(spmBytes, spos)
                                        val sl = slRes.value.toInt()
                                        spos = slRes.nextPos
                                        if (sf == 1 && spos + sl <= subEnd) {
                                            pieceStr = String(spmBytes, spos, sl, Charsets.UTF_8)
                                        }
                                        spos += sl
                                    }
                                    5 -> { // 32-bit float (IEEE 754 little-endian)
                                        if (sf == 2 && spos + 4 <= subEnd) {
                                            pieceScore = ByteBuffer.wrap(spmBytes, spos, 4)
                                                .order(ByteOrder.LITTLE_ENDIAN)
                                                .float
                                        }
                                        spos += 4
                                    }
                                    0 -> {
                                        val vRes = readVarint(spmBytes, spos)
                                        if (sf == 3) pieceType = vRes.value.toInt()
                                        spos = vRes.nextPos
                                    }
                                    1 -> spos += 8
                                    else -> spos = subEnd
                                }
                            }
                            // Type 1 = NORMAL, Type 4 = USER_DEFINED
                            if (pieceStr.isNotEmpty() && (pieceType == 1 || pieceType == 4)) {
                                pieceScores[pieceStr] = pieceScore
                                if (pieceStr.length > maxLen) maxLen = pieceStr.length
                                if (pieceScore < lowest) lowest = pieceScore
                            }
                        }
                        pos = subEnd
                    }
                    0 -> pos = readVarint(spmBytes, pos).nextPos
                    1 -> pos += 8
                    5 -> pos += 4
                    else -> break
                }
            }

            // Parse HuggingFace MarianMT vocab.json ({token: id})
            val tokenToId = HashMap<String, Int>(vocabJson.length() * 2)
            var maxId = maxOf(eosId, padId, 1)
            val keys = vocabJson.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = vocabJson.getInt(k)
                tokenToId[k] = v
                if (v > maxId) maxId = v
            }
            val idToToken = arrayOfNulls<String>(maxId + 1)
            for ((k, v) in tokenToId) {
                if (v in idToToken.indices) idToToken[v] = k
            }
            val unkId = tokenToId["<unk>"] ?: 1

            return SentencePieceTokenizer(
                pieceScores = pieceScores,
                maxPieceLen = minOf(maxLen, 48),
                minScore = lowest - 10f,
                tokenToId = tokenToId,
                idToToken = idToToken,
                unkId = unkId,
                eosId = eosId,
                padId = padId,
            )
        }

        private data class VarintResult(val value: Long, val nextPos: Int)

        private fun readVarint(buf: ByteArray, start: Int): VarintResult {
            var result = 0L
            var shift = 0
            var pos = start
            while (pos < buf.size) {
                val b = buf[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) break
                shift += 7
            }
            return VarintResult(result, pos)
        }
    }
}
