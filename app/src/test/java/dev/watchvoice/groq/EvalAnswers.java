package dev.watchvoice.groq;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Model answers from earlier runs, one JSON object per line, saved as they arrive. An answer is
 * found by the exact request that produced it, so a new prompt, schema or model never matches an
 * old answer, while a corrected expectation is checked again without asking the model.
 */
final class EvalAnswers {
    private static final Pattern PART = Pattern.compile("([0-9.]+)(ms|h|m|s)");

    private final Path file;
    private final Map<String, JSONObject> byRequest = new HashMap<>();
    private final Map<String, JSONObject> latestByPhrase = new HashMap<>();

    EvalAnswers(Path file) throws IOException {
        this.file = file;
        if (!Files.exists(file)) return;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            try {
                remember(new JSONObject(line));
            } catch (JSONException e) {
                // Blank, or cut off while it was written. That phrase is asked again.
            }
        }
    }

    private void remember(JSONObject answer) throws JSONException {
        byRequest.put(answer.getString("request"), answer);
        latestByPhrase.put(answer.getString("say"), answer);
    }

    /** The saved answer to this exact request, or null. */
    synchronized JSONObject get(String request) {
        return byRequest.get(request);
    }

    /** The last answer for a phrase, whatever the prompt was then, or null. */
    synchronized JSONObject latest(String say) {
        return latestByPhrase.get(say);
    }

    synchronized void save(String request, String say, String response, long millis)
            throws IOException, JSONException {
        JSONObject answer = new JSONObject().put("request", request).put("say", say)
                .put("millis", millis).put("response", response);
        Files.createDirectories(file.getParent());
        // Starts with a line break, so a line cut off earlier can't spoil this one.
        Files.write(file, ("\n" + answer).getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        remember(answer);
    }

    /** Identifies a request by everything that is sent, where it goes, and the repeat number. */
    static String request(String endpoint, String body, int repeat) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((endpoint + '\n' + repeat + '\n' + body).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) hex.append(String.format("%02x", b & 255));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Seconds in a Groq reset time such as "15h36m0s" or "547ms"; plain numbers are seconds. */
    static double seconds(String text) {
        if (text == null) return 0;
        Matcher part = PART.matcher(text);
        double total = 0;
        boolean found = false;
        while (part.find()) {
            found = true;
            double n = Double.parseDouble(part.group(1));
            String unit = part.group(2);
            total += unit.equals("h") ? n * 3600 : unit.equals("m") ? n * 60
                    : unit.equals("s") ? n : n / 1000;
        }
        if (found) return total;
        try {
            return Double.parseDouble(text.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * Seconds until {@code wanted} requests are available. Groq's daily allowance refills one
     * request at a time; {@code untilFull} is the time until all of it is back.
     */
    static double refillWait(int wanted, int remaining, int limit, double untilFull) {
        if (wanted <= remaining || remaining >= limit) return 0;
        return (wanted - remaining) * untilFull / (limit - remaining);
    }
}
