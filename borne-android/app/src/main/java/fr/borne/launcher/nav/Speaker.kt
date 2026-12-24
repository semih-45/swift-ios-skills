package fr.borne.launcher.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import fr.borne.launcher.sys.Prefs
import java.util.Locale

/** La voix du guidage. Baisse la musique le temps de la phrase ; sans voix française, un signal sonore. */
object Speaker {
    enum class Voice { UNKNOWN, READY, MISSING }

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var waiting: String? = null
    private var count = 0
    private var deaths = 0
    private var focus: AudioFocusRequest? = null

    var voice = Voice.UNKNOWN
        private set
    var onVoiceKnown: (() -> Unit)? = null

    fun init(context: Context) { app = context.applicationContext }

    private val attributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /** Le moteur met une ou deux secondes à démarrer : on le prépare dès l'aperçu du trajet. */
    fun prepare() {
        if (engine != null) return
        engine = TextToSpeech(app) { status -> main.post { ready(status) } }
    }

    /** Une voix a pu être installée entre-temps : on redemande au moteur. */
    fun recheck() {
        deaths = 0
        if (voice == Voice.MISSING) renew() else prepare()
    }

    private fun ready(status: Int) {
        val tts = engine ?: return
        val french = status == TextToSpeech.SUCCESS &&
            runCatching { tts.setLanguage(Locale.FRANCE) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED) >= TextToSpeech.LANG_AVAILABLE
        voice = if (french) Voice.READY else Voice.MISSING
        if (french) {
            tts.setAudioAttributes(attributes)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) { main.post { if (id == "borne$count") spoken() } }
                @Suppress("OVERRIDE_DEPRECATION") override fun onError(id: String?) { main.post { if (id == "borne$count") lost() } }
            })
        }
        onVoiceKnown?.invoke()
        waiting?.let { waiting = null; say(it) }
    }

    /** [interrupt] : coupe la phrase en cours. À réserver aux ordres qui n'attendent pas. */
    fun say(text: String, interrupt: Boolean = false) {
        if (!Prefs.voice) return
        if (voice != Voice.MISSING) prepare()
        when (voice) {
            Voice.UNKNOWN -> waiting = if (interrupt) text else listOfNotNull(waiting, text).joinToString(" ")
            Voice.MISSING -> chime()
            Voice.READY -> {
                duck()
                count++
                val mode = if (interrupt) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                if (engine?.speak(text, mode, Bundle(), "borne$count") == TextToSpeech.SUCCESS) {
                    main.removeCallbacks(silence)
                    main.postDelayed(silence, 6_000L + text.length * 120L)
                } else {
                    lost()
                }
            }
        }
    }

    fun hush() {
        waiting = null
        count++ // ce que le moteur dira de la phrase coupée ne nous intéresse plus
        main.removeCallbacks(silence)
        engine?.stop()
        unduck()
    }

    private fun spoken() {
        deaths = 0
        main.removeCallbacks(silence)
        unduck()
    }

    /** Certains moteurs meurent en pleine phrase sans prévenir : passé ce délai, on n'attend plus. */
    private val silence = Runnable { lost() }

    /**
     * La phrase n'a pas été dite : signal sonore, et on repart avec un moteur neuf. À la deuxième fois
     * de suite, on s'en tient au signal : mieux vaut cela à l'heure qu'une voix qui ne vient pas.
     */
    private fun lost() {
        chime()
        if (++deaths < 2) {
            renew()
        } else {
            close()
            voice = Voice.MISSING
            onVoiceKnown?.invoke()
        }
    }

    private fun renew() {
        close()
        voice = Voice.UNKNOWN
        prepare()
    }

    private fun close() {
        main.removeCallbacks(silence)
        unduck()
        runCatching { engine?.shutdown() }
        engine = null
    }

    private fun chime() {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 250)
            main.postDelayed({ tone.release() }, 600)
        }
    }

    private val audio get() = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun duck() {
        if (Build.VERSION.SDK_INT >= 26) {
            val request = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attributes).build().also { focus = it }
            audio.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            audio.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        }
    }

    private fun unduck() {
        if (Build.VERSION.SDK_INT >= 26) focus?.let { audio.abandonAudioFocusRequest(it) }
        else @Suppress("DEPRECATION") audio.abandonAudioFocus(null)
    }
}
