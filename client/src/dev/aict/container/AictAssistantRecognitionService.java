package dev.aict.container;

import android.content.Intent;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;

/** Required assistant metadata on Android. Assistant sessions use AICT's own streaming input. */
public final class AictAssistantRecognitionService extends RecognitionService {
    @Override protected void onStartListening(Intent intent, Callback callback) {
        try { callback.error(SpeechRecognizer.ERROR_CLIENT); }
        catch (android.os.RemoteException ignored) {}
    }

    @Override protected void onStopListening(Callback callback) {}
    @Override protected void onCancel(Callback callback) {}
}
