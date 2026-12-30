package dev.aict.container;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.SystemClock;

/** Audio routing for calls without a Telecom CallControl (API 26–33). */
final class LegacyVoiceAudio {
    private final AudioManager audio;
    private int oldMode;
    private boolean oldSpeaker, changedMode, selected;
    private int returnDevice = -1;
    private long deadline;
    private String lastState;

    LegacyVoiceAudio(Context context) {
        audio = context.getSystemService(AudioManager.class);
        try {
            oldMode = audio.getMode();
            oldSpeaker = audio.isSpeakerphoneOn();
            if (oldMode == AudioManager.MODE_NORMAL) {
                audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
                changedMode = true;
            }
        } catch (RuntimeException ignored) {}
    }

    private AudioDeviceInfo target(boolean speaker) {
        AudioDeviceInfo fallback = null;
        for (AudioDeviceInfo d : audio.getAvailableCommunicationDevices()) {
            if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                if (!speaker) return d;
            } else if (speaker) {
                if (d.getId() == returnDevice) return d;
                if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) fallback = d;
            }
        }
        return fallback;
    }

    // A successful routing request can take several polls to become effective.
    private boolean desired;
    String poll(boolean toggle) {
        try {
            boolean modern = Build.VERSION.SDK_INT >= 31;
            AudioDeviceInfo current = modern ? audio.getCommunicationDevice() : null;
            boolean speaker = current == null ? audio.isSpeakerphoneOn()
                : current.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
            AudioDeviceInfo next = modern ? target(speaker) : null;
            boolean available = !modern || next != null;
            long now = SystemClock.elapsedRealtime();
            if (deadline != 0 && speaker == desired) deadline = 0;
            if (deadline != 0 && now >= deadline) {
                deadline = 0;
                return state(available, speaker, "音频路线切换超时", true);
            }
            if (toggle && deadline == 0 && available) {
                desired = !speaker;
                if (modern) {
                    if (!speaker && current != null) returnDevice = current.getId();
                    if (!audio.setCommunicationDevice(next))
                        return state(true, speaker, "系统未允许切换音频路线", true);
                } else audio.setSpeakerphoneOn(desired);
                selected = true;
                deadline = now + 3000;
            }
            return state(available && deadline == 0, speaker, "", toggle);
        } catch (RuntimeException e) {
            deadline = 0;
            return state(false, false, "无法访问通话音频设备", toggle);
        }
    }

    private String state(boolean enabled, boolean speaker, String error, boolean force) {
        String value = enabled + "," + speaker + "," + org.json.JSONObject.quote(error);
        if (!force && value.equals(lastState)) return null;
        lastState = value;
        return value;
    }

    void close() {
        try {
            if (selected) {
                if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice();
                else audio.setSpeakerphoneOn(oldSpeaker);
            }
        } catch (RuntimeException ignored) {}
        try {
            if (changedMode && audio.getMode() == AudioManager.MODE_IN_COMMUNICATION)
                audio.setMode(oldMode);
        } catch (RuntimeException ignored) {}
    }
}
