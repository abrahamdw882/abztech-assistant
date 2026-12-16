package com.abztech.assistant.engine;

/**
 * Interface defining all platform hardware and system capabilities
 * executed by the assistant.
 */
public interface IActionDispatcher {
    boolean setFlashlight(boolean enable);
    boolean toggleFlashlight();
    boolean isFlashlightOn();

    void adjustVolume(int direction);
    void setVolumePercent(int percent);
    void muteVolume();
    void setMaxVolume();

    int getBatteryPercentage();
    boolean isDeviceCharging();
    String getDeviceInfo();

    boolean launchApp(String appName);
    boolean closeApp(String appName);
    void goToHomeScreen();
    boolean setTimer(int seconds);
    boolean setAlarm(int hour, int minute, String message);
    void openSettings(String action);

    /** Dials a number or a contact name. Returns the name/number being called, or null if the contact could not be found. */
    String dialNumber(String numberOrName);
    /** Opens a message composer for a number or contact name. Returns the recipient label, or null if the contact could not be found. */
    String sendSms(String recipient, String message);

    /** action is one of: "play", "pause", "next", "previous". */
    boolean mediaControl(String action);
    /** Asks the default music app to play something matching the query. */
    boolean playMediaSearch(String query);

    /** Both return the new brightness percent, or -1 if the "Modify system settings" permission is missing (the settings page is opened). */
    int setBrightnessPercent(int percent);
    int adjustBrightness(int direction);

    /** Returns false if Do Not Disturb access is not granted yet (the settings page is opened). */
    boolean setDoNotDisturb(boolean enable);

    /** Opens the calendar editor pre-filled with the event. */
    boolean addCalendarEvent(String title, long startMillis);

    String saveNote(String text);
    String getFormattedNotes();
    String clearNotes();
}
