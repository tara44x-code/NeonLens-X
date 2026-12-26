package com.playtranslate.tts

import android.content.Context
import com.playtranslate.Prefs
import com.playtranslate.audio.AudioRequest
import com.playtranslate.audio.PronunciationPlayer
import com.playtranslate.language.SourceLangId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * NeonLens X dubbing: every new translation is read aloud by itself, in the
 * user's language, while [Prefs.dubbingEnabled] is on. It works for one-off
 * captures and for auto-translate, which is what makes it a dub.
 *
 * Fed by [SpokenTranslation] whenever a translation is drawn over the game
 * or shown in a result panel. Before speaking it waits for the text to hold
 * still for [SETTLE_MS], so a game that types its lines out letter by letter
 * is spoken once, when the line is whole, and a line the OCR reads again
 * with a letter or two different is not spoken twice ([isSameLine]).
 *
 * Speech goes through [PronunciationPlayer], so it uses the voice chosen for
 * the target language on the Text-to-speech page: the connected voice
 * service's voice when one is picked, else the device's. A newer line cuts
 * off the one being spoken, as a dub follows the dialogue.
 */
object Dubbing {

    /** How long a translation must stay unchanged before it is spoken. */
    private const val SETTLE_MS = 700L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile private var appContext: Context? = null
    private var pending: Job? = null
    private var lastSpoken: String = ""

    /** Called once from the application's onCreate. */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** A translation has been shown. Thread-safe: hops to the main thread. */
    fun onTranslationShown(text: String) {
        val ctx = appContext ?: return
        if (!Prefs(ctx).dubbingEnabled) return
        scope.launch {
            pending?.cancel()
            pending = launch {
                delay(SETTLE_MS)
                speak(ctx, text)
            }
        }
    }

    /** The switch was turned off: stop at once. */
    fun stop() {
        scope.launch {
            pending?.cancel()
            pending = null
            lastSpoken = ""
            PronunciationPlayer.stop()
        }
    }

    private suspend fun speak(ctx: Context, text: String) {
        if (isSameLine(text, lastSpoken)) return
        val prefs = Prefs(ctx)
        if (!prefs.dubbingEnabled) return
        val lang = SourceLangId.fromCode(prefs.targetLang) ?: return
        lastSpoken = text
        PronunciationPlayer.play(ctx, AudioRequest.sentence(text, lang), awaitCompletion = false)
    }

    /** True when [a] and [b] are the same line read twice: equal once
     *  spaces and punctuation are dropped, or at most one character in ten
     *  apart, which is what OCR noise between two reads of one line looks
     *  like. */
    internal fun isSameLine(a: String, b: String): Boolean {
        val x = normalize(a)
        val y = normalize(b)
        if (x.isEmpty() || y.isEmpty()) return x == y
        if (x == y) return true
        val longest = maxOf(x.length, y.length)
        if (kotlin.math.abs(x.length - y.length) * 10 > longest) return false
        return editDistance(x, y) * 10 <= longest
    }

    private fun normalize(s: String): String =
        s.filter { it.isLetterOrDigit() }.lowercase()

    private fun editDistance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }
}
