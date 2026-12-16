package com.abztech.assistant.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.abztech.assistant.MainActivity;
import com.abztech.assistant.R;
import com.abztech.assistant.data.NotesDatabaseHelper;
import com.abztech.assistant.engine.ActionDispatcher;
import com.abztech.assistant.engine.AssistantBrain;
import com.abztech.assistant.engine.IntentType;
import com.abztech.assistant.speech.SpeechRecognitionManager;
import com.abztech.assistant.speech.TextToSpeechManager;
import com.abztech.assistant.util.PermissionHelper;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Always-on "Hey Amara" listener. Runs as a microphone foreground service, ignores everything that
 * doesn't start with the wake word, and runs the command itself (no UI needed), so it works while the
 * app is closed or the screen is off.
 *
 * It steps aside while MainActivity is visible or the floating overlay is running, because those
 * have their own recognizers and only one can hold the microphone at a time.
 */
public class WakeWordService extends Service implements
        SpeechRecognitionManager.Listener,
        TextToSpeechManager.SpeechCallback {

    public static final String ACTION_STOP = "com.abztech.assistant.action.STOP_WAKE_WORD";
    public static final String EXTRA_LAUNCH_OVERLAY = "launch_overlay";
    private static final String PREFS = "amara_prefs";
    private static final String PREF_ENABLED = "wake_word_enabled";
    private static final String CHANNEL_ID = "amara_wake_word";
    private static final int NOTIFICATION_ID = 4107;
    private static final long FOLLOW_UP_WINDOW_MS = 8000;

    // "hey amara ..." or "amara ..." (plus the ways speech recognizers commonly mishear the name)
    private static final String NAME = "(?:amara|amarah|a\\s?mara|amora|emara|amera)";
    private static final Pattern WAKE = Pattern.compile(
            "^(?:(?:hey|ok|okay|hello|hi)[,\\s]+(?:" + NAME + "|mara)|" + NAME + ")\\b[\\s,.!?:-]*(.*)$");

    public static volatile boolean isRunning = false;
    private static volatile boolean activityVisible = false;
    private static volatile WakeWordService instance;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private SpeechRecognitionManager speechManager;
    private TextToSpeechManager ttsManager;
    private NotesDatabaseHelper notesDb;
    private AssistantBrain brain;

    private boolean pausedForUi = false;
    private boolean pendingFollowUp = false;
    private long followUpUntil = 0;

    // ---- Public controls ----

    public static boolean isEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(PREF_ENABLED, false);
    }

    public static void start(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, true).apply();
        Intent intent = new Intent(context, WakeWordService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static void stop(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, false).apply();
        context.stopService(new Intent(context, WakeWordService.class));
    }

    /** MainActivity calls this from onResume/onPause. */
    public static void setActivityVisible(boolean visible) {
        activityVisible = visible;
        refresh();
    }

    /** Re-checks whether the microphone should be handed to the UI or taken back. */
    public static void refresh() {
        final WakeWordService service = instance;
        if (service != null) {
            service.mainHandler.post(service::applyBusyState);
        }
    }

    // ---- Lifecycle ----

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        isRunning = true;

        if (!PermissionHelper.hasRecordAudioPermission(this)) {
            stopSelf();
            return;
        }

        try {
            startForegroundNotification();
        } catch (Exception e) {
            // e.g. Android 14 refuses to start a microphone service from the background
            e.printStackTrace();
            stopSelf();
            return;
        }

        notesDb = new NotesDatabaseHelper(this);
        brain = new AssistantBrain(new ActionDispatcher(this, notesDb));
        ttsManager = new TextToSpeechManager(this, this);
        speechManager = new SpeechRecognitionManager(this, this);
        speechManager.setContinuousMode(true);

        mainHandler.postDelayed(() -> {
            if (speechManager == null) return;
            if (activityVisible || JarvisOverlayService.isRunning) {
                pausedForUi = true;
            } else {
                speechManager.startListening();
            }
        }, 500);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        instance = null;
        isRunning = false;
        mainHandler.removeCallbacksAndMessages(null);
        if (speechManager != null) {
            try { speechManager.destroy(); } catch (Exception ignored) {}
            speechManager = null;
        }
        if (ttsManager != null) {
            try { ttsManager.shutdown(); } catch (Exception ignored) {}
            ttsManager = null;
        }
        if (notesDb != null) {
            try { notesDb.close(); } catch (Exception ignored) {}
            notesDb = null;
        }
    }

    private void applyBusyState() {
        if (speechManager == null) return;
        boolean busy = activityVisible || JarvisOverlayService.isRunning;
        if (busy && !pausedForUi) {
            pausedForUi = true;
            speechManager.pauseListening();
            if (ttsManager != null) ttsManager.stop();
        } else if (!busy && pausedForUi) {
            pausedForUi = false;
            speechManager.resumeListening();
        }
    }

    private void startForegroundNotification() {
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager != null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Amara wake word", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Keeps Amara listening for \"Hey Amara\".");
            manager.createNotificationChannel(channel);
        }

        int immutable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent openApp = PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class), immutable);
        Intent stopIntent = new Intent(this, WakeWordService.class).setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(this, 1, stopIntent, immutable);

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Amara is listening")
                .setContentText("Say \"Hey Amara\" followed by a command.")
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(openApp)
                .addAction(0, "Stop", stopPending)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    // ---- Speech recognition ----

    @Override
    public void onResults(String recognizedText) {
        if (speechManager == null || pausedForUi) return;

        String heard = recognizedText == null ? "" : recognizedText.trim().toLowerCase(Locale.ROOT);
        String command = null;

        Matcher wake = WAKE.matcher(heard);
        if (wake.find()) {
            command = wake.group(1).trim();
            if (command.isEmpty()) {
                reply("Yes?", true);
                return;
            }
        } else if (System.currentTimeMillis() < followUpUntil) {
            command = heard; // just answered "Yes?" or asked a question, so no wake word needed
        }

        if (command == null || command.isEmpty()) {
            speechManager.resumeListening(); // ambient chatter, ignore it
            return;
        }
        followUpUntil = 0;
        runCommand(command);
    }

    private void runCommand(final String command) {
        speechManager.pauseListening(); // don't hear our own answer
        new Thread(() -> {
            final AssistantBrain.Response response = brain.process(command);
            mainHandler.post(() -> {
                if (response.intentType == IntentType.OVERLAY_MODE) {
                    openAppForOverlay();
                }
                String spoken = response.spokenText != null ? response.spokenText : "";
                reply(spoken, spoken.trim().endsWith("?"));
            });
        }).start();
    }

    private void reply(String text, boolean expectFollowUp) {
        pendingFollowUp = expectFollowUp;
        if (speechManager != null) speechManager.pauseListening();
        if (ttsManager != null) {
            ttsManager.speak(text);
        } else {
            onSpeechCompleted();
        }
    }

    /** The floating overlay is started from the activity (a microphone service can't be started from the background on Android 14). */
    private void openAppForOverlay() {
        try {
            Intent intent = new Intent(this, MainActivity.class);
            intent.putExtra(EXTRA_LAUNCH_OVERLAY, true);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(intent);
        } catch (Exception ignored) {}
    }

    @Override
    public void onSpeechCompleted() {
        mainHandler.post(() -> {
            if (pendingFollowUp) {
                followUpUntil = System.currentTimeMillis() + FOLLOW_UP_WINDOW_MS;
                pendingFollowUp = false;
            }
            if (speechManager != null && !pausedForUi) speechManager.resumeListening();
        });
    }

    @Override
    public void onSpeechError(String error) {
        onSpeechCompleted();
    }

    @Override public void onSpeechStarted() {}
    @Override public void onReadyForSpeech() {}
    @Override public void onBeginningOfSpeech() {}
    @Override public void onRmsChanged(float rmsdB) {}
    @Override public void onPartialResults(String partialText) {}
    @Override public void onError(int errorCode, String errorMessage) {}
    @Override public void onEndOfSpeech() {}
}
