package dev.watchvoice.groq;

/**
 * Watch screens WristSpan can open by voice. Only screens whose COROS code was captured are
 * listed (see docs/coros-protocol.md); {@code CorosVoiceWire} owns the codes.
 */
public enum WatchScreen {
    SLEEP("sleep", "Sleep"),
    WEATHER("weather", "Weather"),
    HEART_RATE("heart_rate", "Heart rate"),
    HEART_RATE_BROADCAST("heart_rate_broadcast", "Heart rate broadcast"),
    FLASHLIGHT("flashlight", "Flashlight"),
    NAVIGATION("navigation", "Navigation"),
    RUN("run", "Run"),
    TRAIL_RUN("trail_run", "Trail run"),
    HIKE("hike", "Hike"),
    WALK("walk", "Walk"),
    STRENGTH("strength", "Strength");

    /** Name in the model contract. */
    final String id;
    /** Name shown in the app. */
    public final String label;

    WatchScreen(String id, String label) {
        this.id = id;
        this.label = label;
    }
}
