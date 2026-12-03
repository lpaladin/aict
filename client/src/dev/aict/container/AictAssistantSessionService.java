package dev.aict.container;

import android.app.KeyguardManager;
import android.content.Intent;
import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;

public final class AictAssistantSessionService extends VoiceInteractionSessionService {
    @Override public VoiceInteractionSession onNewSession(Bundle args) {
        return new VoiceInteractionSession(this) {
            @Override public void onCreate() {
                super.onCreate();
                setUiEnabled(false);
            }

            @Override public void onShow(Bundle arguments, int flags) {
                KeyguardManager keyguard = getSystemService(KeyguardManager.class);
                if (keyguard != null && keyguard.isDeviceLocked()) {
                    finish();
                    return;
                }
                String request = MainActivity.queueAssistantSession();
                try {
                    startAssistantActivity(new Intent(AictAssistantSessionService.this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP));
                } catch (RuntimeException error) {
                    MainActivity.cancelAssistantSession(request);
                    android.util.Log.w("AICT", "Unable to open assistant activity", error);
                } finally {
                    finish();
                }
            }
        };
    }
}
