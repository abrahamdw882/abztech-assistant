package com.abztech.assistant.engine;

import android.Manifest;
import android.app.ActivityManager;
import android.app.NotificationManager;
import android.app.SearchManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.ContactsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.KeyEvent;

import com.abztech.assistant.data.Note;
import com.abztech.assistant.data.NotesDatabaseHelper;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Executes on-device actions such as toggling hardware, launching apps,
 * scheduling alarms/timers, and reading local sensors/status.
 */
public class ActionDispatcher implements IActionDispatcher {

    private final Context context;
    private final NotesDatabaseHelper notesDb;
    private static boolean isFlashlightOn = false;

    public ActionDispatcher(Context context, NotesDatabaseHelper notesDb) {
        this.context = context.getApplicationContext();
        this.notesDb = notesDb;
    }

    public boolean setFlashlight(boolean enable) {
        CameraManager cameraManager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        if (cameraManager == null) return false;

        try {
            for (String id : cameraManager.getCameraIdList()) {
                CameraCharacteristics characteristics = cameraManager.getCameraCharacteristics(id);
                Boolean hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
                if (hasFlash != null && hasFlash && facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    cameraManager.setTorchMode(id, enable);
                    isFlashlightOn = enable;
                    return true;
                }
            }
        } catch (CameraAccessException | IllegalArgumentException | SecurityException e) {
            e.printStackTrace();
        }
        return false;
    }

    public boolean toggleFlashlight() {
        return setFlashlight(!isFlashlightOn);
    }

    public boolean isFlashlightOn() {
        return isFlashlightOn;
    }

    public void adjustVolume(int direction) {
        AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager != null) {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
        }
    }

    public void setVolumePercent(int percent) {
        AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager != null) {
            int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int target = Math.max(0, Math.min(max, (int) Math.round((percent / 100.0) * max)));
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI);
        }
    }

    public void muteVolume() {
        AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager != null) {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI);
        }
    }

    public void setMaxVolume() {
        AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager != null) {
            int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI);
        }
    }

    public int getBatteryPercentage() {
        // Method 1: BatteryManager capacity property (Android 5.0+)
        try {
            BatteryManager bm = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
            if (bm != null) {
                int capacity = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                if (capacity >= 0 && capacity <= 100) {
                    return capacity;
                }
            }
        } catch (Exception ignored) {}

        // Method 2: Sticky Intent BroadcastReceiver (supported across all Android releases)
        try {
            Intent batteryIntent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (batteryIntent != null) {
                int level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                if (level >= 0 && scale > 0) {
                    return Math.round(((float) level / (float) scale) * 100.0f);
                }
            }
        } catch (Exception ignored) {}

        return -1;
    }

    public boolean isDeviceCharging() {
        // Method 1: BatteryManager charging status
        try {
            BatteryManager bm = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
            if (bm != null) {
                int status = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS);
                if (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL) {
                    return true;
                }
            }
        } catch (Exception ignored) {}

        // Method 2: Sticky Intent fallback
        try {
            Intent batteryIntent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (batteryIntent != null) {
                int status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
            }
        } catch (Exception ignored) {}

        return false;
    }

    public String getDeviceInfo() {
        long freeBytes = new StatFs(Environment.getDataDirectory().getPath()).getAvailableBytes();
        long freeGb = freeBytes / (1024 * 1024 * 1024);
        return String.format(Locale.getDefault(),
                "Device: %s %s\nAndroid Version: %s (API %d)\nFree Internal Storage: ~%d GB",
                Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT, freeGb);
    }

    private String findPackageForApp(String appName) {
        if (appName == null || appName.trim().isEmpty()) return null;
        PackageManager pm = context.getPackageManager();
        String target = appName.toLowerCase(Locale.ROOT).trim();
        target = target.replaceAll("^(the\\s+app\\s+|the\\s+application\\s+|app\\s+)", "").trim();

        // Common speech-to-text aliases
        if (target.equals("yt") || target.contains("you tube")) target = "youtube";
        if (target.equals("wa") || target.contains("what's app") || target.contains("whats app")) target = "whatsapp";
        if (target.equals("cam")) target = "camera";
        if (target.equals("calc")) target = "calculator";
        if (target.equals("browser") || target.equals("internet")) target = "chrome";
        if (target.equals("photos")) target = "gallery";
        if (target.equals("music")) target = "spotify";

        // 1. Check real user launcher activities first (guarantees launchable apps)
        Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> launchables = pm.queryIntentActivities(mainIntent, 0);

        ResolveInfo bestMatch = null;
        float highestScore = 0f;

        for (ResolveInfo info : launchables) {
            CharSequence labelSeq = info.loadLabel(pm);
            if (labelSeq == null) continue;
            String label = labelSeq.toString().toLowerCase(Locale.ROOT);
            String pkg = info.activityInfo.packageName.toLowerCase(Locale.ROOT);

            // Exact match
            if (label.equals(target) || pkg.endsWith("." + target) || pkg.equals(target)) {
                return info.activityInfo.packageName;
            }

            // Substring or fuzzy matching
            if (label.contains(target) || target.contains(label)) {
                bestMatch = info;
                highestScore = 0.9f;
            } else {
                float sim = FuzzyMatcher.similarity(label, target);
                if (sim > highestScore && sim > 0.60f) {
                    highestScore = sim;
                    bestMatch = info;
                }
            }
        }

        if (bestMatch != null && bestMatch.activityInfo != null) {
            return bestMatch.activityInfo.packageName;
        }

        // 2. Fallback: Search all installed applications
        try {
            List<ApplicationInfo> apps = pm.getInstalledApplications(PackageManager.GET_META_DATA);
            for (ApplicationInfo app : apps) {
                CharSequence labelSeq = pm.getApplicationLabel(app);
                if (labelSeq == null) continue;
                String label = labelSeq.toString().toLowerCase(Locale.ROOT);
                if (label.contains(target) || target.contains(label) || FuzzyMatcher.similarity(label, target) > 0.65f) {
                    return app.packageName;
                }
            }
        } catch (Exception ignored) {}

        return null;
    }

    @Override
    public boolean launchApp(String targetAppName) {
        String pkg = findPackageForApp(targetAppName);
        if (pkg != null) {
            PackageManager pm = context.getPackageManager();
            Intent launchIntent = pm.getLaunchIntentForPackage(pkg);
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(launchIntent);
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean closeApp(String appName) {
        if (appName == null || appName.trim().isEmpty() || "this app".equalsIgnoreCase(appName.trim()) || "the app".equalsIgnoreCase(appName.trim()) || "current app".equalsIgnoreCase(appName.trim())) {
            goToHomeScreen();
            return true;
        }

        String pkg = findPackageForApp(appName);
        if (pkg != null) {
            try {
                ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) {
                    am.killBackgroundProcesses(pkg);
                }
            } catch (Exception ignored) {}
            goToHomeScreen();
            return true;
        }

        goToHomeScreen();
        return false;
    }

    @Override
    public void goToHomeScreen() {
        try {
            Intent homeIntent = new Intent(Intent.ACTION_MAIN);
            homeIntent.addCategory(Intent.CATEGORY_HOME);
            homeIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(homeIntent);
        } catch (Exception ignored) {}
    }

    public boolean setTimer(int seconds) {
        Intent intent = new Intent(AlarmClock.ACTION_SET_TIMER);
        intent.putExtra(AlarmClock.EXTRA_LENGTH, seconds);
        intent.putExtra(AlarmClock.EXTRA_MESSAGE, "Amara Timer");
        intent.putExtra(AlarmClock.EXTRA_SKIP_UI, false);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (intent.resolveActivity(context.getPackageManager()) != null) {
            context.startActivity(intent);
            return true;
        }
        return false;
    }

    public boolean setAlarm(int hour, int minute, String message) {
        Intent intent = new Intent(AlarmClock.ACTION_SET_ALARM);
        intent.putExtra(AlarmClock.EXTRA_HOUR, hour);
        intent.putExtra(AlarmClock.EXTRA_MINUTES, minute);
        intent.putExtra(AlarmClock.EXTRA_MESSAGE, message != null ? message : "Amara Alarm");
        intent.putExtra(AlarmClock.EXTRA_SKIP_UI, false);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (intent.resolveActivity(context.getPackageManager()) != null) {
            context.startActivity(intent);
            return true;
        }
        return false;
    }

    public void openSettings(String action) {
        // On Android 10+ apps can't flip Wi-Fi themselves, but the quick panel puts the toggle one tap away.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Settings.ACTION_WIFI_SETTINGS.equals(action)) {
            try {
                Intent panel = new Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY);
                panel.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(panel);
                return;
            } catch (Exception ignored) {
                // fall through to the full settings page
            }
        }
        Intent intent = new Intent(action != null ? action : Settings.ACTION_SETTINGS);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    private static final Pattern NUMBER_LIKE = Pattern.compile("^[+0-9 ()-]{3,}$");

    private boolean has(String permission) {
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    /** Looks a spoken name up in the contacts. Returns {displayName, number} or null. Best match: exact, then starts-with, then shortest containing. */
    private String[] resolveContact(String spokenName) {
        if (spokenName == null || spokenName.trim().isEmpty() || !has(Manifest.permission.READ_CONTACTS)) return null;
        String wanted = spokenName.trim().toLowerCase(Locale.ROOT);
        Cursor cursor = null;
        try {
            ContentResolver resolver = context.getContentResolver();
            cursor = resolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER
                    },
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                    new String[]{"%" + wanted + "%"},
                    null);
            if (cursor == null) return null;

            String[] best = null;
            int bestScore = -1;
            while (cursor.moveToNext()) {
                String name = cursor.getString(0);
                String number = cursor.getString(1);
                if (name == null || number == null) continue;
                String lower = name.toLowerCase(Locale.ROOT);
                int score;
                if (lower.equals(wanted)) score = 3000;
                else if (lower.startsWith(wanted + " ") || lower.startsWith(wanted)) score = 2000 - lower.length();
                else score = 1000 - lower.length();
                if (score > bestScore) {
                    bestScore = score;
                    best = new String[]{name, number};
                }
            }
            return best;
        } catch (Exception e) {
            return null;
        } finally {
            if (cursor != null) cursor.close();
        }
    }

    public String dialNumber(String numberOrName) {
        if (numberOrName == null) return null;
        String label;
        String number;
        if (NUMBER_LIKE.matcher(numberOrName.trim()).matches()) {
            number = numberOrName.trim();
            label = number;
        } else {
            String[] hit = resolveContact(numberOrName);
            if (hit == null) return null;
            label = hit[0];
            number = hit[1];
        }

        Uri uri = Uri.parse("tel:" + Uri.encode(number));
        Intent call = new Intent(has(Manifest.permission.CALL_PHONE) ? Intent.ACTION_CALL : Intent.ACTION_DIAL, uri);
        call.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(call);
        } catch (SecurityException e) {
            Intent dial = new Intent(Intent.ACTION_DIAL, uri);
            dial.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(dial);
        }
        return label;
    }

    public String sendSms(String recipient, String message) {
        if (recipient == null) return null;
        String label;
        String number;
        if (NUMBER_LIKE.matcher(recipient.trim()).matches()) {
            number = recipient.trim();
            label = number;
        } else {
            String[] hit = resolveContact(recipient);
            if (hit == null) return null;
            label = hit[0];
            number = hit[1];
        }
        Intent intent = new Intent(Intent.ACTION_SENDTO);
        intent.setData(Uri.parse("smsto:" + Uri.encode(number)));
        intent.putExtra("sms_body", message != null ? message : "");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
        return label;
    }

    // ---- Media ----

    public boolean mediaControl(String action) {
        int keyCode;
        switch (action) {
            case "play": keyCode = KeyEvent.KEYCODE_MEDIA_PLAY; break;
            case "pause": keyCode = KeyEvent.KEYCODE_MEDIA_PAUSE; break;
            case "next": keyCode = KeyEvent.KEYCODE_MEDIA_NEXT; break;
            case "previous": keyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            default: return false;
        }
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) return false;
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        return true;
    }

    public boolean playMediaSearch(String query) {
        Intent intent = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
        intent.putExtra(SearchManager.QUERY, query);
        intent.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (intent.resolveActivity(context.getPackageManager()) == null) return false;
        try {
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ---- Brightness & Do Not Disturb (both need a one-time special permission) ----

    private boolean ensureCanWriteSettings() {
        if (Settings.System.canWrite(context)) return true;
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + context.getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Exception ignored) {}
        return false;
    }

    public int setBrightnessPercent(int percent) {
        if (!ensureCanWriteSettings()) return -1;
        int clamped = Math.max(1, Math.min(100, percent));
        try {
            ContentResolver resolver = context.getContentResolver();
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, Math.round(clamped * 255f / 100f));
            return clamped;
        } catch (Exception e) {
            return -2;
        }
    }

    public int adjustBrightness(int direction) {
        if (!ensureCanWriteSettings()) return -1;
        int current;
        try {
            current = Settings.System.getInt(context.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        } catch (Exception e) {
            current = 128;
        }
        int currentPercent = Math.round(current * 100f / 255f);
        return setBrightnessPercent(currentPercent + direction * 20);
    }

    public boolean setDoNotDisturb(boolean enable) {
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return false;
        if (!manager.isNotificationPolicyAccessGranted()) {
            try {
                Intent intent = new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
            } catch (Exception ignored) {}
            return false;
        }
        // PRIORITY (not NONE) so alarms still ring.
        manager.setInterruptionFilter(enable
                ? NotificationManager.INTERRUPTION_FILTER_PRIORITY
                : NotificationManager.INTERRUPTION_FILTER_ALL);
        return true;
    }

    // ---- Calendar ----

    public boolean addCalendarEvent(String title, long startMillis) {
        Intent intent = new Intent(Intent.ACTION_INSERT)
                .setData(CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, title)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMillis + 60L * 60L * 1000L);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (intent.resolveActivity(context.getPackageManager()) == null) return false;
        try {
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public String saveNote(String text) {
        if (notesDb != null) {
            long id = notesDb.addNote(text);
            return id > 0 ? "Saved note: \"" + text + "\"" : "Could not save note.";
        }
        return "Notes storage unavailable.";
    }

    public String getFormattedNotes() {
        if (notesDb == null) return "Notes storage is not initialized.";
        List<Note> notes = notesDb.getAllNotes();
        if (notes.isEmpty()) {
            return "You don't have any saved notes yet.";
        }

        StringBuilder sb = new StringBuilder("Here are your notes:\n");
        SimpleDateFormat sdf = new SimpleDateFormat("MMM d, h:mm a", Locale.getDefault());
        int count = 1;
        for (Note n : notes) {
            sb.append(count++).append(". ")
                    .append(n.getContent())
                    .append(" (").append(sdf.format(new Date(n.getTimestamp()))).append(")\n");
            if (count > 5) break; // Limit top 5 in voice readout
        }
        return sb.toString().trim();
    }

    public String clearNotes() {
        if (notesDb != null) {
            notesDb.clearAllNotes();
            return "I've cleared all your notes.";
        }
        return "Could not clear notes.";
    }
}
