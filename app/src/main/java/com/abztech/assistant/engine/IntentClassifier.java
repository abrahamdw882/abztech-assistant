package com.abztech.assistant.engine;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * High-speed, deterministic Intent and Entity Extractor.
 * Operates offline in < 1ms without requiring heavy neural networks.
 */
public class IntentClassifier {

    private final OfflineKnowledgeBase knowledgeBase;

    public IntentClassifier(OfflineKnowledgeBase knowledgeBase) {
        this.knowledgeBase = knowledgeBase;
    }

    public IntentResult classify(String rawText, ContextMemory memory) {
        if (rawText == null || rawText.trim().isEmpty()) {
            return new IntentResult(IntentType.UNKNOWN, 0.0f, "");
        }

        String text = rawText.trim().toLowerCase(Locale.ROOT);
        text = text.replaceAll("[?!.,]+$", "").trim();

        // Normalize Amara / Siri / Nova / Jarvis hotwords or prefixes (e.g. "hello amara", "hey amara", "amara", "wake up")
        text = text.replaceAll("^(?:hey\\s+|ok\\s+|hello\\s+|hi\\s+)?(?:amara|ultron|siri|nova|jarvis|assistant|computer)\\s*,?\\s*", "").trim();
        text = text.replaceAll("^(?:wake\\s+up|listen\\s+up|are\\s+you\\s+there)\\s*,?\\s*", "").trim();
        text = text.replaceAll("[?!.,]+$", "").trim();
        if (text.isEmpty() || matchesAny(text, "^(amara|ultron|jarvis|nova|siri)$")) {
            return new IntentResult(IntentType.WAKE_WORD, 1.0f, rawText);
        }


        // 0.5 MEDIA, BRIGHTNESS, DO NOT DISTURB, REMINDERS & CALENDAR
        String cmd = text.replaceAll("^(?:please\\s+|can\\s+you\\s+|could\\s+you\\s+)", "").trim();

        Matcher reminderMatcher = Pattern.compile("^(?:remind\\s+me|set\\s+(?:a\\s+)?reminder|create\\s+(?:a\\s+)?reminder|add\\s+(?:a\\s+)?reminder)\\s*(.*)$").matcher(cmd);
        if (reminderMatcher.find()) {
            IntentResult reminder = new IntentResult(IntentType.REMINDER, 1.0f, rawText);
            String task = extractTimePhrases(reminderMatcher.group(1), reminder);
            task = task.replaceAll("^(?:to|that|about|for)\\s+", "").trim();
            if (!task.isEmpty()) reminder.putSlot("task", task);
            return reminder;
        }

        Matcher eventMatcher = Pattern.compile("^(?:add|create|schedule|put|set\\s+up)\\s+(?:an?\\s+)?(?:event|meeting|appointment)\\s*(?:called|named|titled|for|about|:)?\\s*(.*)$").matcher(cmd);
        if (eventMatcher.find()) {
            IntentResult event = new IntentResult(IntentType.CALENDAR_EVENT, 1.0f, rawText);
            String title = extractTimePhrases(eventMatcher.group(1), event);
            title = title.replaceAll("^(?:to|that|about|for|called|named)\\s+", "").trim();
            if (!title.isEmpty()) event.putSlot("task", title);
            return event;
        }

        if (matchesAny(cmd, "^(?:pause|stop|halt)(?:\\s+(?:the\\s+)?(?:music|song|songs|track|playback|audio|video))?$", "^stop\\s+playing(?:\\s+music)?$")) {
            return new IntentResult(IntentType.MEDIA_PAUSE, 1.0f, rawText);
        }
        if (matchesAny(cmd, "^(?:play|resume|continue|unpause)(?:\\s+(?:the\\s+)?(?:music|song|songs|track|playback|audio))?$")) {
            return new IntentResult(IntentType.MEDIA_PLAY, 1.0f, rawText);
        }
        if (matchesAny(cmd, "^(?:next|skip)(?:\\s+(?:this\\s+|the\\s+)?(?:song|track|music))?$", "^play\\s+(?:the\\s+)?next\\s+(?:song|track)$")) {
            return new IntentResult(IntentType.MEDIA_NEXT, 1.0f, rawText);
        }
        if (matchesAny(cmd, "^(?:previous|go\\s+back)(?:\\s+(?:song|track))?$", "^(?:play\\s+)?(?:the\\s+)?(?:previous|last)\\s+(?:song|track)$")) {
            return new IntentResult(IntentType.MEDIA_PREVIOUS, 1.0f, rawText);
        }

        Matcher brightnessSet = Pattern.compile("^(?:set|change|put)?\\s*(?:the\\s+)?(?:screen\\s+)?brightness\\s+(?:to|at)\\s+(\\d{1,3})\\s*(?:%|percent)?$").matcher(cmd);
        if (brightnessSet.find()) {
            return new IntentResult(IntentType.BRIGHTNESS_SET, 1.0f, rawText).putSlot("percent", brightnessSet.group(1));
        }
        if (matchesAny(cmd, "^(?:max|maximum|full)\\s+(?:screen\\s+)?brightness$", "^(?:set\\s+)?brightness\\s+(?:to\\s+)?(?:max|maximum|full)$")) {
            return new IntentResult(IntentType.BRIGHTNESS_SET, 1.0f, rawText).putSlot("percent", "100");
        }
        if (matchesAny(cmd, "^(?:min|minimum|lowest)\\s+(?:screen\\s+)?brightness$", "^(?:set\\s+)?brightness\\s+(?:to\\s+)?(?:min|minimum|lowest)$")) {
            return new IntentResult(IntentType.BRIGHTNESS_SET, 1.0f, rawText).putSlot("percent", "1");
        }
        if (matchesAny(cmd, "^(?:increase|raise|turn\\s+up|brighten|up)\\s+(?:the\\s+)?(?:screen\\s+)?brightness$", "^brightness\\s+up$", "^make\\s+(?:the\\s+)?screen\\s+brighter$")) {
            return new IntentResult(IntentType.BRIGHTNESS_UP, 1.0f, rawText);
        }
        if (matchesAny(cmd, "^(?:decrease|lower|reduce|turn\\s+down|dim|down)\\s+(?:the\\s+)?(?:screen\\s+)?brightness$", "^brightness\\s+down$", "^make\\s+(?:the\\s+)?screen\\s+dimmer$", "^dim\\s+(?:the\\s+)?screen$")) {
            return new IntentResult(IntentType.BRIGHTNESS_DOWN, 1.0f, rawText);
        }

        String dndName = "(?:do\\s+not\\s+disturb|don'?t\\s+disturb|dnd)(?:\\s+mode)?";
        if (matchesAny(cmd, "^(?:turn\\s+on|enable|activate|switch\\s+on|start)\\s+" + dndName + "$", "^" + dndName + "\\s+on$", "^" + dndName + "$")) {
            return new IntentResult(IntentType.DND_ON, 1.0f, rawText);
        }
        if (matchesAny(cmd, "^(?:turn\\s+off|disable|deactivate|switch\\s+off|stop|end)\\s+" + dndName + "$", "^" + dndName + "\\s+off$")) {
            return new IntentResult(IntentType.DND_OFF, 1.0f, rawText);
        }

        // 1. GREETINGS & CASUAL HUMAN SMALL TALK
        if (matchesAny(text, "^(how\\s+are\\s+you|how're\\s+you|how\\s+are\\s+you\\s+doing|how's\\s+it\\s+going|how\\s+you\\s+doing|you\\s+good|how\\s+have\\s+you\\s+been).*")) {
            return new IntentResult(IntentType.HOW_ARE_YOU, 1.0f, rawText);
        }
        if (matchesAny(text, "^(what's\\s+up|what's\\s+good|whats\\s+up|sup|what\\s+are\\s+you\\s+doing|what\\s+you\\s+doing).*")) {
            return new IntentResult(IntentType.WHATS_UP, 1.0f, rawText);
        }
        if (matchesAny(text, "^(i'm\\s+good|i\\s+am\\s+good|i'm\\s+fine|i'm\\s+doing\\s+well|doing\\s+good|pretty\\s+good|not\\s+much|just\\s+chilling).*")) {
            return new IntentResult(IntentType.USER_STATUS, 1.0f, rawText);
        }
        if (matchesAny(text, "^(hi|hello|hey|hey\\s+there|hi\\s+there|good\\s+(morning|afternoon|evening|day)|greetings)$")) {
            return new IntentResult(IntentType.GREETING, 1.0f, rawText);
        }
        if (matchesAny(text, "^(bye|goodbye|see\\s+ya|exit|quit|close|good\\s+night|gn)$")) {
            return new IntentResult(IntentType.FAREWELL, 1.0f, rawText);
        }
        if (matchesAny(text, "^(thanks|thank\\s+you|appreciate\\s+it|thanks\\s+a\\s+lot|thx)$")) {
            return new IntentResult(IntentType.THANKS, 1.0f, rawText);
        }
        if (matchesAny(text, "^(who\\s+are\\s+you|what\\s+is\\s+your\\s+name|who\\s+made\\s+you|what\\s+are\\s+you)$")) {
            return new IntentResult(IntentType.IDENTITY, 1.0f, rawText);
        }
        if (matchesAny(text, "^(what\\s+can\\s+you\\s+do|help|features|commands|capabilities)$")) {
            return new IntentResult(IntentType.CAPABILITIES, 1.0f, rawText);
        }
        if (matchesAny(text, ".*(tell\\s+(me\\s+)?a\\s+joke|make\\s+me\\s+laugh|joke).*")) {
            return new IntentResult(IntentType.JOKE, 1.0f, rawText);
        }
        if (matchesAny(text, ".*(fun\\s+fact|tell\\s+(me\\s+)?a\\s+fact|give\\s+me\\s+a\\s+fact).*")) {
            return new IntentResult(IntentType.FUN_FACT, 1.0f, rawText);
        }
        if (matchesAny(text, ".*(beatbox|sing|rap).*")) {
            return new IntentResult(IntentType.EASTER_EGG, 1.0f, rawText);
        }

        // 2. HARDWARE CONTROLS - FLASHLIGHT
        if (matchesAny(text, ".*(turn\\s+on\\s+(the\\s+)?(flashlight|torch)|torch\\s+on|flashlight\\s+on|enable\\s+(flashlight|torch)).*")) {
            return new IntentResult(IntentType.FLASHLIGHT_ON, 1.0f, rawText);
        }
        if (matchesAny(text, ".*(turn\\s+off\\s+(the\\s+)?(flashlight|torch)|torch\\s+off|flashlight\\s+off|disable\\s+(flashlight|torch)).*")) {
            return new IntentResult(IntentType.FLASHLIGHT_OFF, 1.0f, rawText);
        }
        if (matchesAny(text, "^(toggle\\s+(?:the\\s+)?(?:flashlight|torch)|flashlight|torch|flash\\s*light)$") || (text.contains("toggle") && (text.contains("flashlight") || text.contains("torch")))) {
            return new IntentResult(IntentType.FLASHLIGHT_TOGGLE, 1.0f, rawText);
        }

        // 3. HARDWARE CONTROLS - VOLUME
        Pattern volSetPattern = Pattern.compile("(?:set\\s+volume\\s+(?:to\\s+)?|volume\\s+to\\s+)([0-9]{1,3})%?");
        Matcher volSetMatcher = volSetPattern.matcher(text);
        if (volSetMatcher.find()) {
            return new IntentResult(IntentType.VOLUME_SET, 1.0f, rawText)
                    .putSlot("level", volSetMatcher.group(1));
        }
        if (matchesAny(text, ".*(volume\\s+up|increase\\s+volume|louder|turn\\s+it\\s+up).*")) {
            return new IntentResult(IntentType.VOLUME_UP, 1.0f, rawText);
        }
        if (matchesAny(text, ".*(volume\\s+down|decrease\\s+volume|lower\\s+volume|quieter|turn\\s+it\\s+down).*")) {
            return new IntentResult(IntentType.VOLUME_DOWN, 1.0f, rawText);
        }
        if (matchesAny(text, "^(mute|silence|mute\\s+volume|mute\\s+sound)$")) {
            return new IntentResult(IntentType.VOLUME_MUTE, 1.0f, rawText);
        }
        if (matchesAny(text, ".*(max\\s+volume|maximum\\s+volume|full\\s+volume).*")) {
            return new IntentResult(IntentType.VOLUME_MAX, 1.0f, rawText);
        }

        // 4. BATTERY & DEVICE
        if (text.contains("battery")
                || matchesAny(text,
                        ".*(?:how\\s+much\\s+(?:battery|charge|juice|power)).*",
                        ".*(?:is\\s+(?:it|the\\s+phone|my\\s+phone|this\\s+device|the\\s+device)\\s+charging).*",
                        ".*(?:charge\\s+level|charging\\s+status|charge\\s+percent|charge\\s+percentage|device\\s+power|power\\s+left).*",
                        "^(?:charging|charge|is\\s+it\\s+charging)$")) {
            return new IntentResult(IntentType.BATTERY_STATUS, 1.0f, rawText);
        }
        if (matchesAny(text, ".*(device\\s+info|phone\\s+info|system\\s+info|what\\s+phone\\s+is\\s+this|android\\s+version|specifications).*")) {
            return new IntentResult(IntentType.DEVICE_INFO, 1.0f, rawText);
        }

        // 5. TIME & DATE
        if (matchesAny(text, ".*(what\\s+time\\s+is\\s+it|tell\\s+(me\\s+)?the\\s+time|current\\s+time|what's\\s+the\\s+time|whats\\s+the\\s+time|what\\s+is\\s+the\\s+time|time\\s+now|the\\s+time|time)$")) {
            return new IntentResult(IntentType.TIME, 1.0f, rawText);
        }
        if (matchesAny(text, ".*(what\\s+day\\s+is\\s+it|what\\s+day\\s+is\\s+today|what\\s+day\\s+today|day\\s+of\\s+the\\s+week|what\\s+day).*")) {
            return new IntentResult(IntentType.DAY_OF_WEEK, 1.0f, rawText);
        }
        if (matchesAny(text, ".*(today'?s?\\s+date|what(?:'s|\\s+is)?\\s+(?:the\\s+)?(?:current\\s+)?date|what\\s+date\\s+is\\s+(?:it|today)|tell\\s+(me\\s+)?(?:the\\s+|today'?s?\\s+)?date|current\\s+date|date\\s+today|whats\\s+the\\s+date|what\\s+is\\s+the\\s+date|date).*")) {
            return new IntentResult(IntentType.DATE, 1.0f, rawText);
        }

        // 6. TIMER & ALARM
        Pattern timerPattern = Pattern.compile("(?:set\\s+(?:a\\s+)?timer\\s+for\\s+)([0-9]+)\\s*(seconds?|sec|minutes?|min|hours?|hr)?");
        Matcher timerMatcher = timerPattern.matcher(text);
        if (timerMatcher.find()) {
            String value = timerMatcher.group(1);
            String unit = timerMatcher.group(2) != null ? timerMatcher.group(2) : "minutes";
            return new IntentResult(IntentType.SET_TIMER, 1.0f, rawText)
                    .putSlot("value", value)
                    .putSlot("unit", unit);
        }

        Pattern alarmPattern = Pattern.compile("(?:set\\s+(?:an?\\s+)?alarm\\s+(?:for\\s+|at\\s+))([0-9]{1,2}(?::[0-9]{2})?\\s*(?:am|pm)?)");
        Matcher alarmMatcher = alarmPattern.matcher(text);
        if (alarmMatcher.find()) {
            return new IntentResult(IntentType.SET_ALARM, 1.0f, rawText)
                    .putSlot("time", alarmMatcher.group(1).trim());
        }

        // 7. NOTES (Offline Local SQLite)
        Pattern takeNotePattern = Pattern.compile("^(?:take\\s+(?:a\\s+)?note|create\\s+(?:a\\s+)?note|write\\s+(?:a\\s+)?note|save\\s+(?:a\\s+)?note|remember\\s+that|note)\\s*[:-]?\\s*(.*)$");
        Matcher takeNoteMatcher = takeNotePattern.matcher(text);
        if (takeNoteMatcher.find()) {
            String noteContent = takeNoteMatcher.group(1).trim();
            if (!noteContent.isEmpty()) {
                return new IntentResult(IntentType.TAKE_NOTE, 1.0f, rawText)
                        .putSlot("content", noteContent);
            }
        }
        if (matchesAny(text, ".*(show\\s+(my\\s+)?notes|read\\s+(my\\s+)?notes|list\\s+(my\\s+)?notes|what\\s+are\\s+my\\s+notes).*")) {
            return new IntentResult(IntentType.SHOW_NOTES, 1.0f, rawText);
        }
        if (matchesAny(text, ".*(clear\\s+(all\\s+)?notes|delete\\s+all\\s+notes).*")) {
            return new IntentResult(IntentType.CLEAR_NOTES, 1.0f, rawText);
        }

        // 8. DISPLAY OVER OTHER APPS / FLOATING OVERLAY MODE
        if (matchesAny(text, ".*(display\\s+over\\s+(the\\s+)?screen|display\\s+over\\s+other\\s+apps|overlay\\s+mode|floating\\s+mode|float\\s+on\\s+screen|floating\\s+arc\\s+reactor|floating\\s+window).*")) {
            return new IntentResult(IntentType.OVERLAY_MODE, 1.0f, rawText);
        }

        // 9. APP LAUNCHER
        Pattern openAppPattern = Pattern.compile("^(?:please\\s+|can\\s+you\\s+|could\\s+you\\s+)?(?:open\\s+up|open|launch|start|run|play)\\s+(?:the\\s+app\\s+|the\\s+application\\s+|app\\s+)?([a-zA-Z0-9 ._'-]+)$");
        Matcher openAppMatcher = openAppPattern.matcher(text);
        if (openAppMatcher.find()) {
            String targetAppLower = openAppMatcher.group(1).trim();
            if (targetAppLower.equalsIgnoreCase("wifi") || targetAppLower.contains("wifi settings")) {
                return new IntentResult(IntentType.SETTINGS_WIFI, 1.0f, rawText);
            }
            if (targetAppLower.equalsIgnoreCase("bluetooth") || targetAppLower.contains("bluetooth settings")) {
                return new IntentResult(IntentType.SETTINGS_BLUETOOTH, 1.0f, rawText);
            }
            if (targetAppLower.equalsIgnoreCase("settings")) {
                return new IntentResult(IntentType.SETTINGS_GENERAL, 1.0f, rawText);
            }

            // Extract original casing from rawText if possible
            Pattern rawAppPattern = Pattern.compile("(?i)^(?:hey\\s+|ok\\s+|hello\\s+|hi\\s+)?(?:amara|ultron|siri|nova|jarvis|assistant)?\\s*,?\\s*(?:please\\s+|can\\s+you\\s+|could\\s+you\\s+)?(?:open\\s+up|open|launch|start|run|play)\\s+(?:the\\s+app\\s+|the\\s+application\\s+|app\\s+)?([a-zA-Z0-9 ._'-]+)[?!.,]*$");
            Matcher rawAppMatcher = rawAppPattern.matcher(rawText.trim());
            String targetApp = (rawAppMatcher.find()) ? rawAppMatcher.group(1).trim() : targetAppLower;

            IntentResult openResult = new IntentResult(IntentType.OPEN_APP, 0.95f, rawText)
                    .putSlot("appName", targetApp);
            if (text.matches("^(?:please\\s+|can\\s+you\\s+|could\\s+you\\s+)?play\\b.*")) {
                openResult.putSlot("isPlay", "true");
            }
            return openResult;
        }

        // 10. CLOSE APP & HOME NAVIGATION
        Pattern closeAppPattern = Pattern.compile("^(?:please\\s+|can\\s+you\\s+|could\\s+you\\s+)?(?:close\\s+down|close|kill|exit|quit|stop|terminate)\\s+(?:the\\s+app\\s+|the\\s+application\\s+|app\\s+)?([a-zA-Z0-9 ._'-]+)$");
        Matcher closeAppMatcher = closeAppPattern.matcher(text);
        if (closeAppMatcher.find()) {
            String targetAppLower = closeAppMatcher.group(1).trim();
            if (targetAppLower.equalsIgnoreCase("all") || targetAppLower.equalsIgnoreCase("all apps") || targetAppLower.equalsIgnoreCase("everything")) {
                return new IntentResult(IntentType.GO_HOME, 1.0f, rawText);
            }
            if (targetAppLower.equalsIgnoreCase("this") || targetAppLower.equalsIgnoreCase("this app") || targetAppLower.equalsIgnoreCase("the app") || targetAppLower.equalsIgnoreCase("it") || targetAppLower.isEmpty()) {
                return new IntentResult(IntentType.CLOSE_APP, 1.0f, rawText).putSlot("appName", "current app");
            }

            Pattern rawAppPattern = Pattern.compile("(?i)^(?:hey\\s+|ok\\s+|hello\\s+|hi\\s+)?(?:amara|ultron|siri|nova|jarvis|assistant)?\\s*,?\\s*(?:please\\s+|can\\s+you\\s+|could\\s+you\\s+)?(?:close\\s+down|close|kill|exit|quit|stop|terminate)\\s+(?:the\\s+app\\s+|the\\s+application\\s+|app\\s+)?([a-zA-Z0-9 ._'-]+)[?!.,]*$");
            Matcher rawAppMatcher = rawAppPattern.matcher(rawText.trim());
            String targetApp = (rawAppMatcher.find()) ? rawAppMatcher.group(1).trim() : targetAppLower;

            return new IntentResult(IntentType.CLOSE_APP, 1.0f, rawText)
                    .putSlot("appName", targetApp);
        }

        if (matchesAny(text, "^(go\\s+home|go\\s+to\\s+home\\s+screen|home\\s+screen|minimize|minimize\\s+all|close\\s+all)$")) {
            return new IntentResult(IntentType.GO_HOME, 1.0f, rawText);
        }

        // 9. TELEPHONY & MESSAGING
        Pattern callPattern = Pattern.compile("^(?:call|dial|phone)\\s+([a-zA-Z0-9 +]+)$");
        Matcher callMatcher = callPattern.matcher(text);
        if (callMatcher.find()) {
            return new IntentResult(IntentType.MAKE_CALL, 0.95f, rawText)
                    .putSlot("target", callMatcher.group(1).trim());
        }

        Pattern smsPattern = Pattern.compile("^(?:send\\s+(?:an?\\s+)?(?:sms|message|text)\\s+to\\s+)([a-zA-Z0-9 +]+)(?:\\s+saying\\s+(.*))?$");
        Matcher smsMatcher = smsPattern.matcher(text);
        if (smsMatcher.find()) {
            String recipient = smsMatcher.group(1).trim();
            String msg = smsMatcher.group(2) != null ? smsMatcher.group(2).trim() : "";
            return new IntentResult(IntentType.SEND_SMS, 0.95f, rawText)
                    .putSlot("recipient", recipient)
                    .putSlot("message", msg);
        }

        // 10. MATH & UNIT CONVERSIONS
        Double previousAns = (memory != null) ? memory.getLastMathResult() : null;
        String mathResult = MathEvaluator.evaluate(text, previousAns);
        if (mathResult != null) {
            return new IntentResult(IntentType.MATH_CALCULATION, 0.98f, rawText)
                    .putSlot("mathResult", mathResult);
        }

        // 11. OFFLINE ENCYCLOPEDIC KNOWLEDGE
        String knowledgeAnswer = knowledgeBase.findAnswer(text);
        if (knowledgeAnswer != null) {
            return new IntentResult(IntentType.OFFLINE_KNOWLEDGE, 0.95f, rawText)
                    .putSlot("answer", knowledgeAnswer);
        }

        // 12. FALLBACK WITH FUZZY APPS OR UNKNOWN
        return new IntentResult(IntentType.UNKNOWN, 0.0f, rawText);
    }


    private static final Pattern DELAY_PATTERN = Pattern.compile("\\bin\\s+(\\d+)\\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?)\\b");
    private static final Pattern CLOCK_PATTERN = Pattern.compile("\\b(?:at|by)\\s+(\\d{1,2}(?::\\d{2})?\\s*(?:a\\.?m\\.?|p\\.?m\\.?)?)(?=\\s|$)");
    private static final Pattern DAY_PATTERN = Pattern.compile("\\b(tomorrow|today|tonight)\\b");

    /** Pulls "in 10 minutes", "at 5 pm" and "tomorrow/today" out of a phrase into slots; returns what is left (the task/title). */
    private static String extractTimePhrases(String rest, IntentResult result) {
        String s = rest == null ? "" : rest;
        Matcher m = DELAY_PATTERN.matcher(s);
        if (m.find()) {
            result.putSlot("delayValue", m.group(1)).putSlot("delayUnit", m.group(2));
            s = s.substring(0, m.start()) + " " + s.substring(m.end());
        }
        m = CLOCK_PATTERN.matcher(s);
        if (m.find()) {
            result.putSlot("time", m.group(1).trim());
            s = s.substring(0, m.start()) + " " + s.substring(m.end());
        }
        m = DAY_PATTERN.matcher(s);
        if (m.find()) {
            result.putSlot("day", m.group(1).equals("tomorrow") ? "tomorrow" : "today");
            s = s.substring(0, m.start()) + " " + s.substring(m.end());
        }
        return s.replaceAll("\\s+", " ").trim();
    }

    private boolean matchesAny(String text, String... patterns) {
        for (String p : patterns) {
            if (text.matches(p)) return true;
        }
        return false;
    }
}
