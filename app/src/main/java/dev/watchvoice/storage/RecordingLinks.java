package dev.watchvoice.storage;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Resolves the history and playable audio shared by the library and shopping list. */
public final class RecordingLinks {
    public static final String PERFORMED_ACTION = "performedAction";
    public static final String SHOPPING_ADD = "shopping.add";

    private RecordingLinks() {}

    public enum ActionStatus {
        SHOPPING_ADDED,
        NOT_CONFIRMED,
        NONE
    }

    public static ActionStatus actionStatus(JSONObject speech, boolean linkedToShopping) {
        String outcome = speech.optString("action", "");
        // Existing item linkage can recover a successful save if transcript metadata was not saved.
        if (linkedToShopping
                || SHOPPING_ADD.equals(speech.optString(PERFORMED_ACTION))
                || (!speech.has(PERFORMED_ACTION) && outcome.startsWith("Added: "))) {
            return ActionStatus.SHOPPING_ADDED;
        }
        if (outcome.startsWith("Checking for a supported action")) {
            return ActionStatus.NOT_CONFIRMED;
        }
        return ActionStatus.NONE;
    }

    /** How long processing may take before a missing result counts as stuck. */
    static final long PROCESSING_WINDOW_MS = 3 * 60_000;

    /**
     * Inbox line for a recording without a Shopping link: the saved result in plain words, or
     * that it is still processing.
     */
    public static String statusText(JSONObject speech, boolean saved, long ageMillis) {
        boolean recent = ageMillis >= 0 && ageMillis < PROCESSING_WINDOW_MS;
        if (!saved) return recent ? "Processing…" : "Not transcribed";
        String outcome = speech.optString("action", "").trim();
        if (outcome.startsWith("Checking for a supported action")) {
            return recent ? "Checking for an action…" : "Action not confirmed";
        }
        if (outcome.isEmpty() || outcome.equals("No supported action found")) {
            return "Saved as a note";
        }
        return outcome;
    }

    public static boolean validSource(String source) {
        return RecordingFiles.isRecording(source);
    }

    public static Set<String> shoppingSources(JSONArray items) {
        Set<String> result = new HashSet<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String source = item.optString("source");
            if (validSource(source)) result.add(source);
        }
        return Collections.unmodifiableSet(result);
    }

    /** Require the original recording; an orphaned WAV is not a valid link. */
    public static File audioFor(File directory, String source) {
        if (!validSource(source)) return null;
        File ogg = new File(directory, source);
        if (!ogg.isFile()) return null;
        File wav = RecordingFiles.sidecar(ogg, ".wav");
        return wav.isFile() ? wav : ogg;
    }
}
