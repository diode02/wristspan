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
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Sends the phrase list to a real model with the app's own prompt, schema and parser. Uses the
 * network and an API key, so it only runs through scripts/voice-eval.sh. Answers are remembered,
 * so a stopped run continues where it left off.
 */
public final class VoiceModelEval {
    private enum Verdict { RIGHT, MISSED, WRONG_ACTION, NOT_TESTED }

    private record Question(VoicePhrases.Phrase phrase, String body, String request) {}

    private record Answer(VoicePhrases.Phrase phrase, Verdict verdict, String got, long millis,
            long tokensIn, long tokensOut, boolean remembered) {}

    @Test public void answersThePhraseList() throws Exception {
        String names = System.getenv("VOICE_EVAL_MODEL");
        assumeTrue("Run scripts/voice-eval.sh", names != null);
        long problems = 0;
        for (String name : names.split(",")) problems += new Run(name).evaluate();
        assertEquals("Phrases wrong or not tested", 0, problems);
    }

    /** One model's run over the phrase list. */
    private static final class Run {
        final String name, endpoint, key;
        final JSONObject model;
        final EvalAnswers answers;
        final int maxFailures = Integer.parseInt(env("VOICE_EVAL_MAX_FAILURES", "3"));
        final int reserve = Integer.parseInt(env("VOICE_EVAL_RESERVE", "5"));
        final AtomicInteger failures = new AtomicInteger();
        /** Why no more questions are sent, or null while the run goes on. */
        volatile String stopped;
        int remaining = -1, limit;
        double untilFull;

        Run(String name) throws Exception {
            this.name = name;
            model = new JSONObject(VoicePhrases.resource("/voice-models.json")).getJSONObject(name);
            endpoint = env("VOICE_EVAL_ENDPOINT", model.getString("endpoint"));
            key = System.getenv(model.getString("key"));
            assertTrue("Set " + model.getString("key"), key != null && !key.isBlank());
            // Gradle runs unit tests in app/. The local folder is not in Git.
            answers = new EvalAnswers(Paths.get(
                    env("VOICE_EVAL_ANSWERS", "../local/voice-eval"), name + ".jsonl"));
        }

        /** Returns how many phrases were wrong or not tested. */
        long evaluate() throws Exception {
            Pattern only = Pattern.compile(env("VOICE_EVAL_ONLY", ""), Pattern.CASE_INSENSITIVE);
            boolean keyOnly = "1".equals(System.getenv("VOICE_EVAL_KEY_PHRASES"));
            boolean fresh = "1".equals(System.getenv("VOICE_EVAL_FRESH"));
            int repeats = Integer.parseInt(env("VOICE_EVAL_REPEAT", "1"));
            List<Answer> results = new ArrayList<>();
            List<Question> open = new ArrayList<>();
            for (VoicePhrases.Phrase phrase : VoicePhrases.all()) {
                if (!only.matcher(phrase.say).find() || (keyOnly && !phrase.key)) continue;
                String body = GroqActions.request(phrase.say, VoicePhrases.NOW)
                        .put("model", model.getString("model")).toString();
                for (int i = 0; i < repeats; i++) {
                    String request = EvalAnswers.request(endpoint, body, i);
                    JSONObject saved = fresh ? null : answers.get(request);
                    if (saved == null) open.add(new Question(phrase, body, request));
                    else results.add(grade(phrase, saved, true));
                }
            }
            // Failed before, then never asked, then the rest, each with the key phrases first.
            Map<VoicePhrases.Phrase, Integer> rank = new HashMap<>();
            for (Question q : open) rank.put(q.phrase, rank(q.phrase));
            open.sort(Comparator.comparing(q -> rank.get(q.phrase)));

            ExecutorService pool =
                    Executors.newFixedThreadPool(Integer.parseInt(env("VOICE_EVAL_THREADS", "4")));
            try {
                List<Future<Answer>> pending = new ArrayList<>();
                for (Question q : open) pending.add(pool.submit(() -> ask(q)));
                for (Future<Answer> answer : pending) results.add(answer.get());
            } finally {
                pool.shutdownNow();
            }
            assertTrue("No phrase matched", !results.isEmpty());
            return report(this, results);
        }

        private int rank(VoicePhrases.Phrase phrase) throws JSONException {
            JSONObject last = answers.latest(phrase.say);
            if (last != null && grade(phrase, last, true).verdict != Verdict.RIGHT) return 0;
            return (last == null ? 1 : 3) + (phrase.key ? 0 : 1);
        }

        private synchronized void stop(String reason) {
            if (stopped == null) stopped = reason;
        }

        private Answer ask(Question q) throws Exception {
            String problem = "stopped";
            long deadline = System.nanoTime() + 15 * 60_000_000_000L;
            for (int errors = 0; errors < 5 && stopped == null;) {
                long start = System.nanoTime();
                if (start - deadline > 0) {
                    problem = "waited 15 min for the per-minute limit";
                    break;
                }
                int status;
                String retryAfter, response;
                HttpURLConnection http = (HttpURLConnection) new URL(endpoint).openConnection();
                try {
                    http.setInstanceFollowRedirects(false);
                    http.setConnectTimeout(8000);
                    http.setReadTimeout(30000);
                    http.setDoOutput(true);
                    http.setRequestProperty("Authorization", "Bearer " + key);
                    http.setRequestProperty("Content-Type", "application/json");
                    try (OutputStream out = http.getOutputStream()) {
                        out.write(q.body.getBytes(StandardCharsets.UTF_8));
                    }
                    status = http.getResponseCode();
                    retryAfter = http.getHeaderField("retry-after");
                    response = status == 200 ? read(http.getInputStream()) : "";
                    allowance(http);
                } catch (IOException e) {
                    problem = e.getClass().getSimpleName();
                    errors++;
                    Thread.sleep(1000);
                    continue;
                } finally {
                    http.disconnect();
                }
                if (status == 429 || status >= 500) {
                    // Waiting for the per-minute limit is normal and costs no request.
                    problem = "HTTP " + status;
                    if (status != 429) errors++;
                    double wait = retryAfter == null ? 2 : EvalAnswers.seconds(retryAfter);
                    if (wait > 60) // A daily limit, not a per-minute one.
                        stop("daily limit reached; more is available in " + time(wait));
                    else Thread.sleep((long) (wait * 1000) + 250);
                    continue;
                }
                if (status != 200) {
                    stop("the server answered HTTP " + status);
                    break;
                }
                answers.save(q.request, q.phrase.say, response,
                        (System.nanoTime() - start) / 1_000_000);
                Answer answer = grade(q.phrase, answers.get(q.request), false);
                if (answer.verdict != Verdict.RIGHT && failures.incrementAndGet() == maxFailures)
                    stop(maxFailures + " new failures; fix these first, or run again to go on");
                return answer;
            }
            return new Answer(q.phrase, Verdict.NOT_TESTED, problem, 0, 0, 0, false);
        }

        /** Keeps a few of the day's requests back, when the server reports a limit. */
        private synchronized void allowance(HttpURLConnection http) {
            int left = http.getHeaderFieldInt("x-ratelimit-remaining-requests", -1);
            if (left < 0) return;
            remaining = left;
            limit = http.getHeaderFieldInt("x-ratelimit-limit-requests", left);
            untilFull = EvalAnswers.seconds(http.getHeaderField("x-ratelimit-reset-requests"));
            if (left <= reserve) stop("only " + left + " requests left for today");
        }

        /** Checks a saved or new response against what the phrase should lead to now. */
        private static Answer grade(VoicePhrases.Phrase phrase, JSONObject saved, boolean remembered)
                throws JSONException {
            String response = saved.getString("response");
            long millis = saved.getLong("millis"), in = 0, out = 0;
            try {
                JSONObject usage = new JSONObject(response).optJSONObject("usage");
                if (usage != null) {
                    in = usage.optLong("prompt_tokens");
                    out = usage.optLong("completion_tokens");
                }
                VoiceAction.Decision got = GroqActions.response(response, VoicePhrases.NOW);
                boolean right = describe(got).equals(describe(phrase.decision()));
                boolean acted = got.action != VoiceAction.NONE && got.action != VoiceAction.MISSING_TIME;
                return new Answer(phrase,
                        right ? Verdict.RIGHT : acted ? Verdict.WRONG_ACTION : Verdict.MISSED,
                        describe(got), millis, in, out, remembered);
            } catch (JSONException e) {
                // The app rejects such an answer and does nothing.
                return new Answer(phrase, Verdict.MISSED, "invalid answer", millis, in, out, remembered);
            }
        }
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

    private static long report(Run run, List<Answer> answers) throws Exception {
        long untested = answers.stream().filter(a -> a.verdict == Verdict.NOT_TESTED).count();
        long remembered = answers.stream().filter(a -> a.remembered).count();
        long asked = answers.size() - untested - remembered;
        StringBuilder text = new StringBuilder("Model: " + run.name + "\n");
        for (boolean heldOut : new boolean[] {false, true}) {
            long total = answers.stream().filter(a -> a.phrase.heldOut == heldOut
                    && a.verdict != Verdict.NOT_TESTED).count();
            text.append(heldOut ? "New wording: " : "Known phrases: ")
                    .append(count(answers, heldOut, Verdict.RIGHT)).append(" of ").append(total)
                    .append(" right, ").append(count(answers, heldOut, Verdict.WRONG_ACTION))
                    .append(" did the wrong thing, ").append(count(answers, heldOut, Verdict.MISSED))
                    .append(" did nothing or gave the wrong hint\n");
        }
        text.append("Asked now: ").append(asked).append(", remembered: ").append(remembered)
                .append(", still to test: ").append(untested).append('\n');
        if (run.stopped != null) text.append("Stopped early: ").append(run.stopped).append('\n');
        else if (untested > 0) text.append("Not tested because of: ")
                .append(answers.stream().filter(a -> a.verdict == Verdict.NOT_TESTED)
                        .map(Answer::got).distinct().collect(Collectors.joining(", "))).append('\n');
        if (run.remaining >= 0) {
            text.append("Requests left today: ").append(run.remaining).append(" of ").append(run.limit);
            double wait = EvalAnswers.refillWait((int) untested + run.reserve, run.remaining,
                    run.limit, run.untilFull);
            if (untested > 0) text.append(wait == 0 ? "; enough to finish now"
                    : "; enough to finish in " + time(wait));
            text.append('\n');
        }
        long[] times = answers.stream().filter(a -> a.verdict != Verdict.NOT_TESTED && !a.remembered)
                .mapToLong(Answer::millis).sorted().toArray();
        if (times.length > 0)
            text.append("Time: half under ").append(times[times.length / 2]).append(" ms, 95% under ")
                    .append(times[(int) Math.min(times.length - 1, times.length * 0.95)]).append(" ms\n")
                    .append("Tokens: ")
                    .append(answers.stream().filter(a -> !a.remembered).mapToLong(Answer::tokensIn).sum())
                    .append(" in, ")
                    .append(answers.stream().filter(a -> !a.remembered).mapToLong(Answer::tokensOut).sum())
                    .append(" out\n");
        boolean showAll = "1".equals(System.getenv("VOICE_EVAL_SHOW_HELDOUT"));
        for (Answer a : answers) {
            if (a.verdict == Verdict.RIGHT || a.verdict == Verdict.NOT_TESTED) continue;
            // Tuning the prompt to these phrases would make their score meaningless.
            text.append("\n").append(a.verdict).append(": ")
                    .append(a.phrase.heldOut && !showAll ? "(new wording, hidden)"
                            : a.phrase.say + "\n  expected " + describe(a.phrase.decision())
                                    + "\n  got      " + a.got);
        }
        Path file = Paths.get("build/reports/voice-eval/" + run.name + ".txt");
        Files.createDirectories(file.getParent());
        Files.write(file, text.append('\n').toString().getBytes(StandardCharsets.UTF_8));
        return answers.stream().filter(a -> a.verdict != Verdict.RIGHT).count();
    }

    private static String time(double seconds) {
        long minutes = (long) Math.ceil(seconds / 60);
        return minutes < 60 ? "about " + minutes + " min"
                : "about " + minutes / 60 + " h " + minutes % 60 + " min";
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

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
