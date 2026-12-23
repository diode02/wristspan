package dev.watchvoice.capture;

/** Android-free status rules for voice takeover, shared by the service and Settings. */
public final class TakeoverStatus {
    public enum Access { NOT_RUNNING, UNSUPPORTED, NEEDS_PERMISSION, GRANTED }

    public static final String OFF = "Off";
    public static final String READY = "Ready";
    static final String NOT_RUNNING = "Start Shizuku to use voice takeover";
    static final String UNSUPPORTED = "Update Shizuku to use voice takeover";
    static final String NEEDS_PERMISSION = "Allow WristSpan in Shizuku";
    static final String CONNECTING = "Connecting to Shizuku…";
    static final String NOT_INSTALLED = "Install Shizuku to use voice takeover";
    static final String START_AND_RETURN = "Start Shizuku, then come back here";
    static final String WAITING_FOR_WATCH = "Waiting for the watch";

    private TakeoverStatus() {}

    /** Status inside the capture service. */
    public static String of(boolean enabled, Access access, boolean connected, String commandFailure) {
        if (!enabled) return OFF;
        switch (access) {
            case NOT_RUNNING: return NOT_RUNNING;
            case UNSUPPORTED: return UNSUPPORTED;
            case NEEDS_PERMISSION: return NEEDS_PERMISSION;
            default:
                if (!connected) return CONNECTING;
                return commandFailure != null ? commandFailure : READY;
        }
    }

    /** The reason to alert the user, or null when takeover is ready or switched off. */
    public static String problem(String status) {
        return OFF.equals(status) || READY.equals(status) ? null : status;
    }

    /** Settings text, which also covers a missing Shizuku app and a stopped capture service. */
    public static String forSettings(boolean enabled, boolean installed, Access access,
            boolean serviceRunning, String serviceStatus) {
        if (!enabled) return OFF;
        // A running Shizuku server answers even when its app is a fork we can't see.
        if (!installed && access == Access.NOT_RUNNING) return NOT_INSTALLED;
        if (access == Access.NOT_RUNNING) return START_AND_RETURN;
        if (access != Access.GRANTED) return of(true, access, false, null);
        return serviceRunning ? serviceStatus : WAITING_FOR_WATCH;
    }

    /** The home screen mentions a switched-off takeover only to people who have used it. */
    static boolean showOffNotice(boolean usedBefore, boolean enabled, boolean hidden) {
        return usedBefore && !enabled && !hidden;
    }

    /** Settings shows Open/Get Shizuku when Shizuku itself needs attention. */
    public static boolean needsShizukuApp(boolean enabled, Access access) {
        return enabled && (access == Access.NOT_RUNNING || access == Access.UNSUPPORTED);
    }

    /** Settings shows Allow in Shizuku only when Shizuku runs but WristSpan is not allowed. */
    public static boolean needsPermission(boolean enabled, Access access) {
        return enabled && access == Access.NEEDS_PERMISSION;
    }
}
