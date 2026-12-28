package com.deepseek.android.harness.ui

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** Text-to-speech reader exposing the message being read and the current sentence for highlighting. */
class TtsReader(context: Context) {
    var speakingMessageId by mutableStateOf<String?>(null)
        private set
    var currentSentence by mutableStateOf<String?>(null)
        private set

    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: Pair<String, String>? = null
    private var spans: List<SentenceSpan> = emptyList()
    private var currentUtterance: String? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            main.post {
                ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    runCatching { tts?.language = Locale.getDefault() }
                    pending?.let { (id, text) -> pending = null; start(id, text) }
                } else {
                    pending = null
                    clear()
                }
            }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                main.post { if (utteranceId == currentUtterance) clear() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                main.post { if (utteranceId == currentUtterance) clear() }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                main.post { if (utteranceId == currentUtterance) clear() }
            }

            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                main.post {
                    if (utteranceId == currentUtterance) {
                        val sentence = sentenceAtOffset(spans, start)
                        if (sentence != null) currentSentence = sentence.text
                    }
                }
            }
        })
    }

    fun speak(messageId: String, text: String) {
        stopInternal()
        clear()
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (ready) {
            start(messageId, clean)
        } else {
            // Engine still starting (or unavailable): show pending highlight; failure clears it.
            pending = messageId to clean
            spans = splitSentencesWithOffsets(clean)
            speakingMessageId = messageId
            currentSentence = spans.firstOrNull()?.text
        }
    }

    private fun start(messageId: String, text: String) {
        spans = splitSentencesWithOffsets(text)
        speakingMessageId = messageId
        currentSentence = spans.firstOrNull()?.text
        val utteranceId = "deepseek-msg-${System.nanoTime()}"
        currentUtterance = utteranceId
        val params = Bundle().apply { putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId) }
        val result = runCatching { tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId) }.getOrDefault(TextToSpeech.ERROR)
        if (result == TextToSpeech.ERROR) clear()
    }

    fun stop() {
        stopInternal()
        clear()
    }

    private fun stopInternal() {
        pending = null
        currentUtterance = null
        runCatching { tts?.stop() }
    }

    private fun clear() {
        speakingMessageId = null
        currentSentence = null
        spans = emptyList()
        currentUtterance = null
        pending = null
    }

    fun shutdown() {
        stopInternal()
        clear()
        runCatching { tts?.shutdown() }
        tts = null
        ready = false
    }
}
