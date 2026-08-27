package br.com.riobusrj.data.network

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Localiza o primeiro objeto ou array de payload em uma resposta que pode ter
 * avisos de servidores PHP/.NET antes do JSON.
 */
internal object JsonFraming {

    private data class Frame(val opening: Char, val start: Int)

    fun extract(raw: String): String {
        var candidateStart = -1
        val stack = ArrayDeque<Frame>()
        val fallbackCandidates = ArrayList<Pair<Int, Int>>()
        var inString = false
        var escaped = false

        for (index in raw.indices) {
            val character = raw[index]

            if (candidateStart == -1) {
                if (character == '[' || character == '{') {
                    candidateStart = index
                    stack.addLast(Frame(character, index))
                    fallbackCandidates.clear()
                }
                continue
            }

            if (inString) {
                when {
                    escaped -> escaped = false
                    character == '\\' -> escaped = true
                    character == '"' -> inString = false
                }
                continue
            }

            when (character) {
                '"' -> inString = true
                '[', '{' -> stack.addLast(Frame(character, index))
                ']', '}' -> {
                    val expectedOpening = if (character == ']') '[' else '{'
                    if (stack.lastOrNull()?.opening != expectedOpening) {
                        fallbackCandidates.firstValid(raw)?.let { return it }
                        candidateStart = -1
                        stack.clear()
                        fallbackCandidates.clear()
                    } else {
                        val closedFrame = stack.removeLast()
                        if (stack.isEmpty()) {
                            val candidate = raw.substring(candidateStart, index + 1)
                            if (isPayload(candidate)) return candidate
                            candidateStart = -1
                            fallbackCandidates.clear()
                        } else if (stack.size == 1) {
                            fallbackCandidates += closedFrame.start to index
                        }
                    }
                }
            }
        }
        return fallbackCandidates.firstValid(raw) ?: "[]"
    }

    private fun List<Pair<Int, Int>>.firstValid(raw: String): String? {
        for ((start, end) in this) {
            val candidate = raw.substring(start, end + 1)
            if (isPayload(candidate)) return candidate
        }
        return null
    }

    private fun isPayload(candidate: String): Boolean = try {
        when (val element = Json.parseToJsonElement(candidate)) {
            is JsonObject -> true
            is JsonArray -> element.isEmpty() ||
                element.first() is JsonObject || element.first() is JsonArray
            else -> false
        }
    } catch (_: SerializationException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }
}
