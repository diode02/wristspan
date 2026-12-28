package dev.watchvoice.groq;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

/**
 * Sends the phrase list to a real model with the app's own prompt, schema and parser. Uses the
 * network and an API key, so it only runs through scripts/voice-eval.sh.
 */
public final class VoiceModelEval {
    private enum Verdict { RIGHT, MISSED, WRONG_ACTION, NOT_TESTED }

    private record Answer(VoicePhrases.Phrase phrase, Verdict verdict, String got, long millis,
            long tokensIn, long tokensOut) {}

    @Test public void answersThePhraseList() throws Exception {
        String names = System.getenv("VOICE_EVAL_MODEL");
        assumeTrue("Run scripts/voice-eval.sh", names != null);
        // Limits are per model, so models can run side by side.
        ExecutorService models = Executors.newCachedThreadPool();
        List<Future<Long>> wrong = new ArrayList<>();
        for (String name : names.split(",")) wrong.add(models.submit(() -> evaluate(name)));
        models.shutdown();
        long total = 0;
        for (Future<Long> count : wrong) total += count.get();
        assertEquals("Phrases wrong or not tested", 0, total);
    }

    /** Returns how many answers were wrong or missing. */
    private long evaluate(String name) throws Exception {
        JSONObject model = new JSONObject(VoicePhrases.resource("/voice-models.json")).getJSONObject(name);
        String key = System.getenv(model.getString("key"));
        assertTrue("Set " + model.getString("key"), key != null && !key.isBlank());
        Pattern only = Pattern.compile(env("VOICE_EVAL_ONLY", ""), Pattern.CASE_INSENSITIVE);

        ExecutorService pool =
                Executors.newFixedThreadPool(Integer.parseInt(env("VOICE_EVAL_THREADS", "4")));
        List<Answer> answers = new ArrayList<>();
        try {
            List<Future<Answer>> pending = new ArrayList<>();
            for (VoicePhrases.Phrase phrase : VoicePhrases.all())
                if (only.matcher(phrase.say).find())
                    for (int i = 0; i < Integer.parseInt(env("VOICE_EVAL_REPEAT", "1")); i++)
                        pending.add(pool.submit(() -> ask(model, key, phrase)));
            for (Future<Answer> answer : pending) answers.add(answer.get());
        } finally {
            pool.shutdownNow();
        }
        return report(name, answers);
    }

    private Answer ask(JSONObject model, String key, VoicePhrases.Phrase phrase) throws Exception {
        byte[] body = GroqActions.request(phrase.say, VoicePhrases.NOW)
                .put("model", model.getString("model")).toString().getBytes(StandardCharsets.UTF_8);
        URL url = new URL(env("VOICE_EVAL_ENDPOINT", model.getString("endpoint")));
        String problem = "";
        for (int attempt = 0; attempt < 10; attempt++) {
            long start = System.nanoTime();
            int status;
            String retryAfter, answer;
            HttpURLConnection http = (HttpURLConnection) url.openConnection();
            try {
                http.setInstanceFollowRedirects(false);
                http.setConnectTimeout(8000);
                http.setReadTimeout(30000);
                http.setDoOutput(true);
                http.setRequestProperty("Authorization", "Bearer " + key);
                http.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = http.getOutputStream()) {
                    out.write(body);
                }
                status = http.getResponseCode();
                retryAfter = http.getHeaderField("retry-after");
                answer = status == 200 ? read(http.getInputStream()) : "";
            } catch (IOException e) {
                problem = e.getClass().getSimpleName();
                Thread.sleep(1000);
                continue;
            } finally {
                http.disconnect();
            }
            long millis = (System.nanoTime() - start) / 1_000_000;
            if (status == 429 || status >= 500) {
                problem = "HTTP " + status;
                double wait = retryAfter == null ? 2 : seconds(retryAfter);
                if (wait > 60) break; // A daily limit, not a per-minute one.
                Thread.sleep((long) (wait * 1000) + 250);
                continue;
            }
            if (status != 200)
                return new Answer(phrase, Verdict.NOT_TESTED, "HTTP " + status, millis, 0, 0);
            JSONObject usage = new JSONObject(answer).optJSONObject("usage");
            long in = usage == null ? 0 : usage.optLong("prompt_tokens");
            long out = usage == null ? 0 : usage.optLong("completion_tokens");
            try {
                VoiceAction.Decision got = GroqActions.response(answer, VoicePhrases.NOW);
                VoiceAction.Decision want = phrase.decision();
                boolean right = describe(got).equals(describe(want));
                boolean acted = got.action != VoiceAction.NONE && got.action != VoiceAction.MISSING_TIME;
                return new Answer(phrase,
                        right ? Verdict.RIGHT : acted ? Verdict.WRONG_ACTION : Verdict.MISSED,
                        describe(got), millis, in, out);
            } catch (JSONException e) {
                // The app rejects such an answer and does nothing.
                return new Answer(phrase, Verdict.MISSED, "invalid answer", millis, in, out);
            }
        }
        return new Answer(phrase, Verdict.NOT_TESTED, problem, 0, 0, 0);
    }

    /** A decision as comparable text. Wording that does not change the result is ignored. */
    static String describe(VoiceAction.Decision d) {
        StringBuilder text = new StringBuilder(d.action.id);
        for (String item : d.items) text.append(" [").append(plain(item)).append(']');
        if (d.seconds > 0) text.append(' ').append(d.seconds).append(" s");
        if (d.wrongDay) text.append(" refused: wrong day");
        else if (d.at != null) text.append(' ').append(d.at);
        if (d.repeatDays != 0) text.append(" days=").append(d.repeatDays);
        if (!d.note.isEmpty()) text.append(" \"").append(plain(d.note)).append('"');
        if (d.screen != null) text.append(' ').append(d.screen.id);
        if (d.missing != null) text.append(' ').append(d.missing.id);
        return text.toString();
    }

    private static String plain(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[.!]+$", "")
                .replaceFirst("^(a|an|the|some) ", "").trim();
    }

    private static long report(String model, List<Answer> answers) throws Exception {
        StringBuilder text = new StringBuilder("Model: " + model + "\n");
        for (boolean heldOut : new boolean[] {false, true}) {
            long total = answers.stream().filter(a -> a.phrase.heldOut == heldOut
                    && a.verdict != Verdict.NOT_TESTED).count();
            text.append(heldOut ? "New wording: " : "Known phrases: ")
                    .append(count(answers, heldOut, Verdict.RIGHT)).append(" of ").append(total)
                    .append(" right, ").append(count(answers, heldOut, Verdict.WRONG_ACTION))
                    .append(" did the wrong thing, ").append(count(answers, heldOut, Verdict.MISSED))
                    .append(" did nothing\n");
        }
        long[] times = answers.stream().filter(a -> a.verdict != Verdict.NOT_TESTED)
                .mapToLong(Answer::millis).sorted().toArray();
        if (times.length > 0)
            text.append("Time: half under ").append(times[times.length / 2]).append(" ms, 95% under ")
                    .append(times[(int) Math.min(times.length - 1, times.length * 0.95)]).append(" ms\n");
        text.append("Tokens: ").append(answers.stream().mapToLong(Answer::tokensIn).sum())
                .append(" in, ").append(answers.stream().mapToLong(Answer::tokensOut).sum()).append(" out\n");
        long untested = answers.stream().filter(a -> a.verdict == Verdict.NOT_TESTED).count();
        if (untested > 0) text.append("Not tested: ").append(untested).append(" (limits or errors)\n");
        boolean showAll = "1".equals(System.getenv("VOICE_EVAL_SHOW_HELDOUT"));
        for (Answer a : answers) {
            if (a.verdict == Verdict.RIGHT) continue;
            // Tuning the prompt to these phrases would make their score meaningless.
            boolean hide = a.phrase.heldOut && !showAll && a.verdict != Verdict.NOT_TESTED;
            text.append("\n").append(a.verdict).append(": ")
                    .append(hide ? "(new wording, hidden)" : a.phrase.say + "\n  expected "
                            + describe(a.phrase.decision()) + "\n  got      " + a.got);
        }
        Path file = Paths.get("build/reports/voice-eval/" + model + ".txt");
        Files.createDirectories(file.getParent());
        Files.write(file, text.append('\n').toString().getBytes(StandardCharsets.UTF_8));
        assertTrue("No phrase matched", !answers.isEmpty());
        return answers.stream().filter(a -> a.verdict != Verdict.RIGHT).count();
    }

    private static long count(List<Answer> answers, boolean heldOut, Verdict verdict) {
        return answers.stream().filter(a -> a.phrase.heldOut == heldOut && a.verdict == verdict).count();
    }

    private static String read(InputStream in) throws IOException {
        try (in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static double seconds(String value) {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return 2;
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
