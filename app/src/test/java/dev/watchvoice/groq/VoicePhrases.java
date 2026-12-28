package dev.watchvoice.groq;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** The shared phrase list: what someone says, and the decision the app should reach. */
public final class VoicePhrases {
    /** Monday afternoon. Every expected date in the list is relative to this. */
    public static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 21, 14, 5);

    public static final class Phrase {
        public final String say;
        /** Expected model answer, as in the response schema. */
        final JSONObject expect;
        /** Kept out of the prompt's examples, to show how the model does on new wording. */
        final boolean heldOut;
        /** Part of the short list for a quick check. */
        final boolean key;

        Phrase(JSONObject json) throws JSONException {
            say = json.getString("say");
            expect = json.getJSONObject("expect");
            String tags = json.has("tags") ? json.getJSONArray("tags").toString() : "";
            heldOut = tags.contains("\"heldout\"");
            key = tags.contains("\"key\"");
        }

        public VoiceAction.Decision decision() throws JSONException {
            return VoiceAction.parse(new JSONObject().put("decision", expect).toString(), NOW);
        }
    }

    private VoicePhrases() {}

    public static List<Phrase> all() throws IOException, JSONException {
        JSONArray json = new JSONArray(resource("/voice-commands.json"));
        List<Phrase> phrases = new ArrayList<>();
        for (int i = 0; i < json.length(); i++) phrases.add(new Phrase(json.getJSONObject(i)));
        return phrases;
    }

    public static String resource(String name) throws IOException {
        try (InputStream in = VoicePhrases.class.getResourceAsStream(name)) {
            if (in == null) throw new IOException("Missing test resource " + name);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
