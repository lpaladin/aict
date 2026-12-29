package dev.aict.container;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Bundle;
import android.os.OutcomeReceiver;
import android.telecom.CallAttributes;
import android.telecom.CallControl;
import android.telecom.CallControlCallback;
import android.telecom.CallEndpoint;
import android.telecom.CallEventCallback;
import android.telecom.CallException;
import android.telecom.DisconnectCause;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import java.util.List;
import java.util.function.Consumer;

final class VoiceTelecom implements CallControlCallback, CallEventCallback {
    private static final String CHANNEL = "aict_voice_calls";
    private static final String HANGUP = "dev.aict.container.END_VOICE_CALL";
    private static final int NOTIFICATION = 18770;
    private final MainActivity activity;
    private CallControl control;
    private CallEndpoint currentEndpoint;
    private CallEndpoint previousNonSpeaker;
    private List<CallEndpoint> endpoints = java.util.Collections.emptyList();
    private boolean switchingSpeaker;
    private boolean routeDecided;
    private static final String SPEAKER_KEY = "speaker_enabled";

    private android.content.SharedPreferences routePreferences() {
        return activity.getSharedPreferences("aict_voice", android.content.Context.MODE_PRIVATE);
    }

    // Telecom delivers activation, current route and available routes independently.
    private void restoreSpeaker() {
        if (closed || routeDecided || !started || control == null || currentEndpoint == null || endpoints.isEmpty()) return;
        int current = currentEndpoint.getEndpointType();
        if (current != CallEndpoint.TYPE_EARPIECE && current != CallEndpoint.TYPE_SPEAKER) {
            routeDecided = true;
            return;
        }
        for (CallEndpoint endpoint : endpoints) {
            int type = endpoint.getEndpointType();
            if (type != CallEndpoint.TYPE_SPEAKER && type != CallEndpoint.TYPE_EARPIECE) {
                routeDecided = true;
                return;
            }
        }
        boolean desired = routePreferences().getBoolean(SPEAKER_KEY, speakerOn());
        if (desired == speakerOn()) {
            routeDecided = true;
            return;
        }
        CallEndpoint target = findEndpoint(desired ? CallEndpoint.TYPE_SPEAKER : CallEndpoint.TYPE_EARPIECE);
        if (target != null) changeSpeaker(target, false);
    }
    private boolean closed;
    private boolean started;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable timeout = () -> {
        if (!started) fail(new IllegalStateException("接通超时"));
    };

    private final BroadcastReceiver hangup = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (HANGUP.equals(intent.getAction())) end();
        }
    };

    VoiceTelecom(MainActivity activity) {
        this.activity = activity;
    }

    void connect() {
        main.postDelayed(timeout, 12000);
        try {
            TelecomManager telecom = activity.getSystemService(TelecomManager.class);
            PhoneAccountHandle account = new PhoneAccountHandle(
                new ComponentName(activity, VoiceTelecom.class), "aict_voice");
            telecom.registerPhoneAccount(PhoneAccount.builder(account, "AICT")
                .setCapabilities(PhoneAccount.CAPABILITY_SUPPORTS_TRANSACTIONAL_OPERATIONS)
                .addSupportedUriScheme(PhoneAccount.SCHEME_SIP)
                .build());
            CallAttributes attributes = new CallAttributes.Builder(account,
                CallAttributes.DIRECTION_OUTGOING, "AICT", Uri.parse("sip:aict@local.invalid")).build();
            telecom.addCall(attributes, activity.getMainExecutor(), new OutcomeReceiver<CallControl, CallException>() {
                @Override public void onResult(CallControl result) {
                    main.post(() -> activate(result));
                }
                @Override public void onError(CallException error) { main.post(() -> fail(error)); }
            }, this, this);
        } catch (RuntimeException error) { fail(error); }
    }

    private void activate(CallControl result) {
        if (closed) {
            disconnect(result);
            return;
        }
        control = result;
        try {
            postNotification();
        } catch (RuntimeException error) {
            android.util.Log.w("AICT", "Unable to show voice-call notification", error);
        }
        try {
            control.setActive(activity.getMainExecutor(), new OutcomeReceiver<Void, CallException>() {
                @Override public void onResult(Void ignored) {
                    main.post(() -> {
                        if (closed) return;
                        started = true;
                        main.removeCallbacks(timeout);
                        restoreSpeaker();
                        activity.startVoiceMedia(VoiceTelecom.this);
                    });
                }
                @Override public void onError(CallException error) { main.post(() -> fail(error)); }
            });
        } catch (RuntimeException error) { fail(error); }
    }

    private void postNotification() {
        NotificationManager manager = activity.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "AICT 语音通话", NotificationManager.IMPORTANCE_DEFAULT));
        activity.registerReceiver(hangup, new IntentFilter(HANGUP), Context.RECEIVER_NOT_EXPORTED);
        PendingIntent end = PendingIntent.getBroadcast(activity, NOTIFICATION,
            new Intent(HANGUP).setPackage(activity.getPackageName()),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent open = PendingIntent.getActivity(activity, NOTIFICATION,
            new Intent(activity, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        manager.notify(NOTIFICATION, new Notification.Builder(activity, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_call).setContentIntent(open)
            .setOngoing(true).setCategory(Notification.CATEGORY_CALL)
            .setContentTitle("AICT 语音通话")
            .addAction(new Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(activity, android.R.drawable.ic_menu_close_clear_cancel),
                "挂断", end).build()).build());
    }

    private void disconnect(CallControl call) {
        call.disconnect(new DisconnectCause(DisconnectCause.LOCAL), activity.getMainExecutor(),
            new OutcomeReceiver<Void, CallException>() {
                @Override public void onResult(Void ignored) {}
                @Override public void onError(CallException error) {
                    android.util.Log.w("AICT", "Telecom disconnect failed", error);
                }
            });
    }

    void end() {
        if (!cleanup()) return;
        if (control != null) disconnect(control);
    }

    private boolean cleanup() {
        if (closed) return false;
        closed = true;
        main.removeCallbacks(timeout);
        activity.getSystemService(NotificationManager.class).cancel(NOTIFICATION);
        try { activity.unregisterReceiver(hangup); }
        catch (IllegalArgumentException ignored) {}
        activity.stopVoiceMedia(this);
        return true;
    }

    private void fail(Exception error) {
        if (closed) return;
        android.util.Log.w("AICT", "Telecom call failed", error);
        end();
        android.widget.Toast.makeText(activity, "Android 通话接入失败：" + error.getMessage(),
            android.widget.Toast.LENGTH_LONG).show();
    }

    @Override public void onDisconnect(DisconnectCause cause, Consumer<Boolean> result) {
        main.post(() -> { cleanup(); result.accept(true); });
    }
    @Override public void onSetActive(Consumer<Boolean> result) { result.accept(!closed); }
    @Override public void onSetInactive(Consumer<Boolean> result) { result.accept(false); }
    @Override public void onAnswer(int type, Consumer<Boolean> result) { result.accept(false); }
    @Override public void onCallStreamingStarted(Consumer<Boolean> result) { result.accept(false); }
    private boolean speakerOn() {
        return currentEndpoint != null && currentEndpoint.getEndpointType() == CallEndpoint.TYPE_SPEAKER;
    }

    private CallEndpoint findEndpoint(int type) {
        for (CallEndpoint endpoint : endpoints)
            if (endpoint.getEndpointType() == type) return endpoint;
        return null;
    }

    private CallEndpoint speakerTarget() {
        if (currentEndpoint == null) return null;
        if (!speakerOn()) return findEndpoint(CallEndpoint.TYPE_SPEAKER);
        for (CallEndpoint endpoint : endpoints)
            if (previousNonSpeaker != null && endpoint.getIdentifier().equals(previousNonSpeaker.getIdentifier()))
                return endpoint;
        CallEndpoint earpiece = findEndpoint(CallEndpoint.TYPE_EARPIECE);
        if (earpiece != null) return earpiece;
        for (CallEndpoint endpoint : endpoints)
            if (endpoint.getEndpointType() != CallEndpoint.TYPE_SPEAKER) return endpoint;
        return null;
    }

    void publishSpeakerState() {
        publishSpeakerState("");
    }

    private void publishSpeakerState(String error) {
        if (closed) return;
        activity.updateVoiceSpeaker(this, started && !switchingSpeaker && speakerTarget() != null,
            speakerOn(), error);
    }

    void toggleSpeaker() {
        CallEndpoint target = speakerTarget();
        if (closed || !started || control == null || switchingSpeaker || target == null) {
            publishSpeakerState();
            return;
        }
        changeSpeaker(target, true);
    }

    private void changeSpeaker(CallEndpoint target, boolean remember) {
        routeDecided = true;
        switchingSpeaker = true;
        try {
            control.requestCallEndpointChange(target, activity.getMainExecutor(),
                new OutcomeReceiver<Void, CallException>() {
                    @Override public void onResult(Void ignored) {
                        main.post(() -> {
                            if (remember) routePreferences().edit().putBoolean(SPEAKER_KEY,
                                target.getEndpointType() == CallEndpoint.TYPE_SPEAKER).apply();
                            finishSpeakerSwitch("");
                        });
                    }
                    @Override public void onError(CallException error) {
                        main.post(() -> finishSpeakerSwitch("音频路线切换失败"));
                    }
                });
        } catch (RuntimeException error) {
            finishSpeakerSwitch("音频路线切换失败");
        }
    }

    private void finishSpeakerSwitch(String error) {
        switchingSpeaker = false;
        publishSpeakerState(error);
    }

    @Override public void onCallEndpointChanged(CallEndpoint endpoint) {
        main.post(() -> {
            currentEndpoint = endpoint;
            if (!speakerOn()) previousNonSpeaker = endpoint;
            restoreSpeaker();
            publishSpeakerState();
        });
    }

    @Override public void onAvailableCallEndpointsChanged(List<CallEndpoint> available) {
        main.post(() -> {
            endpoints = new java.util.ArrayList<>(available);
            restoreSpeaker();
            publishSpeakerState();
        });
    }
    @Override public void onMuteStateChanged(boolean muted) { main.post(() -> activity.setVoiceMuted(this, muted)); }
    @Override public void onCallStreamingFailed(int reason) {}
    @Override public void onEvent(String event, Bundle extras) {}
}
