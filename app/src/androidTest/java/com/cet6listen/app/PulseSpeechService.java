package com.cet6listen.app;

import android.media.AudioFormat;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;
import android.speech.tts.Voice;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** A small test engine that uses distinct tones for English and Chinese. */
public final class PulseSpeechService extends TextToSpeechService {
    private static final String ENGLISH = "cet6-test-en";
    private static final String CHINESE = "cet6-test-zh";

    @Override protected String[] onGetLanguage() {
        return new String[] {"eng", "USA", ""};
    }

    @Override protected int onIsLanguageAvailable(String lang, String country, String variant) {
        return lang.equals("eng") || lang.equals("zho") || lang.equals("chi")
            ? TextToSpeech.LANG_COUNTRY_AVAILABLE : TextToSpeech.LANG_NOT_SUPPORTED;
    }

    @Override protected int onLoadLanguage(String lang, String country, String variant) {
        return onIsLanguageAvailable(lang, country, variant);
    }

    @Override public List<Voice> onGetVoices() {
        return Arrays.asList(
            new Voice(ENGLISH, Locale.US, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, Collections.emptySet()),
            new Voice(CHINESE, Locale.SIMPLIFIED_CHINESE, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, Collections.emptySet())
        );
    }

    @Override public String onGetDefaultVoiceNameFor(String lang, String country, String variant) {
        if (lang.equals("eng")) return ENGLISH;
        if (lang.equals("zho") || lang.equals("chi")) return CHINESE;
        return null;
    }

    @Override public int onIsValidVoiceName(String name) {
        return ENGLISH.equals(name) || CHINESE.equals(name) ? TextToSpeech.SUCCESS : TextToSpeech.ERROR;
    }

    @Override public int onLoadVoice(String name) {
        return onIsValidVoiceName(name);
    }

    @Override protected void onStop() {}

    @Override protected void onSynthesizeText(SynthesisRequest request, SynthesisCallback callback) {
        int rate = 16_000;
        if (callback.start(rate, AudioFormat.ENCODING_PCM_16BIT, 1) != TextToSpeech.SUCCESS) return;
        String text = request.getCharSequenceText().toString();
        int amplitude;
        if (CHINESE.equals(request.getVoiceName())) {
            amplitude = "斧头".equals(text) ? 8000 : 9000;
        } else if (ENGLISH.equals(request.getVoiceName())) {
            switch (text) {
                case "ax": amplitude = 3500; break;
                case "A.": amplitude = 2500; break;
                case "ex": amplitude = 4000; break;
                default: amplitude = 3000;
            }
        } else {
            amplitude = 1000;
        }
        byte[] audio = new byte[Math.min(callback.getMaxBufferSize(), 6400)];
        for (int i = 0; i < audio.length / 2; i++) {
            short sample = (short) (Math.sin(2 * Math.PI * i * 280 / rate) * amplitude);
            audio[2*i] = (byte) sample;
            audio[2*i + 1] = (byte) (sample >> 8);
        }
        if (callback.audioAvailable(audio, 0, audio.length) == TextToSpeech.SUCCESS) callback.done();
    }
}
