package fr.borne.launcher

import android.os.Looper
import android.speech.tts.TextToSpeech
import fr.borne.launcher.nav.Speaker
import fr.borne.launcher.sys.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowTextToSpeech
import org.robolectric.shadows.ShadowToneGenerator
import java.time.Duration
import java.util.Locale

/** Quoi qu'il arrive au moteur de voix, le conducteur doit entendre quelque chose. */
@RunWith(RobolectricTestRunner::class)
class SpeakerTest {
    private val engine: TextToSpeech get() = ShadowTextToSpeech.getLastTextToSpeechInstance()
    private val spoken: List<String> get() = shadowOf(engine).spokenTextList
    private val beeps get() = ShadowToneGenerator.getPlayedTones().size

    @Before fun moteurEnFrancais() {
        Prefs.voice = true
        ShadowTextToSpeech.addLanguageAvailability(Locale.FRANCE)
        Fixtures.put(Speaker, "voice", Speaker.Voice.MISSING) // un moteur neuf à chaque test
        Speaker.recheck()
        answer()
    }

    @Test fun uneVoixQuiMarcheParleSansSignal() {
        Speaker.say("Dans 300 mètres, tournez à droite.")
        Speaker.say("Tournez à droite.", interrupt = true)
        pass(30)
        assertEquals(listOf("Dans 300 mètres, tournez à droite.", "Tournez à droite."), spoken)
        assertEquals(Speaker.Voice.READY, Speaker.voice)
        assertEquals(0, beeps)
    }

    @Test fun uneVoixQuiMeurtLaissePlaceAuSignal() {
        val first = engine
        mute()
        Speaker.say("Un")
        pass(20)
        assertTrue(shadowOf(first).isShutdown)
        assertNotSame(first, engine)
        assertEquals(1, beeps)

        // Le moteur de rechange meurt aussi : on n'insiste plus.
        answer()
        mute()
        Speaker.say("Deux")
        pass(20)
        assertEquals(Speaker.Voice.MISSING, Speaker.voice)
        Speaker.say("Trois")
        assertEquals(3, beeps)

        // Au trajet suivant, on lui redonne sa chance.
        Speaker.prepare()
        answer()
        Speaker.say("Quatre")
        assertEquals(listOf("Quatre"), spoken)
    }

    @Test fun unePhraseCoupeeNEstPasUnePanne() {
        Speaker.say("En route vers Versailles.")
        val sentence = "borne${Fixtures.peek(Speaker, "count")}"
        Speaker.hush()
        @Suppress("DEPRECATION")
        shadowOf(engine).utteranceProgressListener.onError(sentence)
        pass(30)
        assertEquals(Speaker.Voice.READY, Speaker.voice)
        assertEquals(0, beeps)
    }

    private fun answer() {
        shadowOf(engine).onInitListener.onInit(TextToSpeech.SUCCESS)
        pass(0)
    }

    /** Un moteur qui s'est arrêté ne donne plus jamais de nouvelles. */
    private fun mute() { engine.setOnUtteranceProgressListener(null) }

    private fun pass(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))
}
