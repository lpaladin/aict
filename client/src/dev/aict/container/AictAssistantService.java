package dev.aict.container;

import android.service.voice.VoiceInteractionService;
import android.service.voice.VoiceInteractionSession;

public final class AictAssistantService extends VoiceInteractionService {
    @Override public void onReady() {
        super.onReady();
        setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST
            | VoiceInteractionSession.SHOW_WITH_SCREENSHOT);
    }
}
