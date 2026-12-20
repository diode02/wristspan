package dev.watchvoice.capture;

/** Runs in the Shizuku shell process. Only stops the COROS app. */
interface ICorosControl {
    /** Shizuku's reserved transaction for ending the user service process. */
    void destroy() = 16777114;

    /** Force-stops the COROS app. Returns the command's exit code, or a negative error. */
    int stopCoros() = 1;
}
