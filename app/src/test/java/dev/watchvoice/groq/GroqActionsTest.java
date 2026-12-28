package dev.watchvoice.groq;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;

public final class GroqActionsTest {
    private static final java.time.LocalDateTime NOW =
            java.time.LocalDateTime.of(2026, 12, 21, 14, 5);

    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
    }

    private static String wrap(String content, String reason) throws Exception {
        return new JSONObject()
                .put(
                        "choices",
                        new JSONArray()
                                .put(
                                        new JSONObject()
                                                .put("finish_reason", reason)
                                                .put(
                                                        "message",
                                                        new JSONObject().put("content", content))))
                .toString();
    }

    private static void reject(String json, String reason) throws Exception {
        try {
            GroqActions.response(wrap(json, reason), NOW);
            throw new AssertionError("Unexpected action: " + json);
        } catch (JSONException expected) {
        }
    }

    @Test
    public void verifiesExpectedBehavior() throws Exception {
        String raw = "Shopping, add oat milk and 2 bananas.";
        JSONObject request = GroqActions.request(raw, NOW);
        // Model evaluations must send the request as the phone does, in the same order.
        check(request.toString().startsWith("{\"model\":"), "request keeps its key order");
        check(request.getString("model").equals("openai/gpt-oss-20b"), "expected model");
        check(request.getInt("temperature") == 0, "repeatable decisions");
        JSONArray messages = request.getJSONArray("messages");
        check(
                messages.getJSONObject(0).getString("content").contains("shopping.add"),
                "system action contract");
        check(
                new JSONObject(messages.getJSONObject(1).getString("content"))
                        .getString("transcript")
                        .equals(raw),
                "unmodified transcript as user data");
        JSONObject input = new JSONObject(messages.getJSONObject(1).getString("content"));
        check(input.getString("now").equals("2026-12-21T14:05"), "local time sent");
        check(input.getString("weekday").equals("Monday"), "weekday sent");
        JSONObject schema = request.getJSONObject("response_format").getJSONObject("json_schema");
        check(schema.getBoolean("strict"), "strict schema enabled");
        JSONArray variants =
                schema.getJSONObject("schema")
                        .getJSONObject("properties")
                        .getJSONObject("decision")
                        .getJSONArray("anyOf");
        check(variants.length() == VoiceAction.values().length && variants.length() == 7, "only supported options");
        String add =
                "{\"decision\":{\"action\":\"shopping.add\",\"items\":[\" oat milk \",\"2"
                        + " bananas\",\"OAT MILK\"]}}";
        VoiceAction.Decision result = GroqActions.response(wrap(add, "stop"), NOW);
        check(
                result.action == VoiceAction.SHOPPING_ADD
                        && result.items.equals(Arrays.asList("oat milk", "2 bananas")),
                "multi-item mapping");
        check(
                GroqActions.response(wrap("{\"decision\":{\"action\":\"none\"}}", "stop"), NOW).action
                        == VoiceAction.NONE,
                "unsupported/ambiguous is no-op");
        reject(
                """
                {"decision":{"action":"reminder.create","message":"stretch","delaySeconds":1200}}
                """,
                "stop");
        reject(add, "length");
        reject(add + " extra", "stop");
        reject("{\"decision\":{\"action\":\"shopping.remove\",\"items\":[\"milk\"]}}", "stop");
        reject("{\"decision\":{\"action\":\"shopping.add\",\"items\":[1]}}", "stop");
        reject("{\"decision\":{\"action\":\"shopping.add\",\"items\":[\"\"]}}", "stop");
        reject("{\"decision\":{\"action\":\"shopping.add\",\"items\":[]}}", "stop");
        reject("{\"decision\":{\"action\":\"none\",\"items\":[\"milk\"]}}", "stop");
        reject(
                "{\"decision\":{\"action\":\"shopping.add\",\"items\":[\"milk\"],\"extra\":true}}",
                "stop");
    }
}
