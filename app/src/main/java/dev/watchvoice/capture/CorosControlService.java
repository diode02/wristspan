package dev.watchvoice.capture;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/** Shizuku user service: runs with shell rights and can only force-stop the COROS app. */
public final class CorosControlService extends ICorosControl.Stub {
    static final String COROS_PACKAGE = "com.yf.smart.coros.dist";

    public CorosControlService() {}

    @Override public void destroy() {
        System.exit(0);
    }

    @Override public int stopCoros() {
        try {
            Process process = new ProcessBuilder("am", "force-stop", COROS_PACKAGE)
                    .redirectErrorStream(true)
                    .start();
            process.getInputStream().close();
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroy();
                return -3;
            }
            return process.exitValue();
        } catch (IOException e) {
            return -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -2;
        }
    }
}
