package com.careinn.caresign;

import android.util.Log;
import android.webkit.JavascriptInterface;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * JavaScript <-> LED bridge.
 *
 * Exposed to the web page as  window.CareSignLed  (see MainActivity).
 * Hardware: 10.1" WA series (RK3288) LED controller
 * Confirmed on device:
 *   0x04 = Red (occupied)
 *   0x05 = Green (available)
 *   0x06 = Blue
 */
public class LedBridge {
    private static final String TAG = "CareSignLed";
    private static final String LED_NODE = "/sys/devices/platform/led_con_h/zigbee_reset";

    /** false = use confirmed preset codes (0x04 red, 0x05 green, 0x06 blue). */
    private static final boolean CUSTOM_RGB_SUPPORTED = false;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private volatile int generation = 0;
    private int lastR = 0, lastG = 255, lastB = 0;

    @JavascriptInterface public void occupied()  { solid(255, 0, 0); }
    @JavascriptInterface public void available() { solid(0, 255, 0); }
    @JavascriptInterface public void off()       { solid(0, 0, 0); }

    @JavascriptInterface public void setColor(int r, int g, int b) {
        solid(clamp(r), clamp(g), clamp(b));
    }

    @JavascriptInterface public void rainbow() {
        final int my = ++generation;
        io.execute(() -> { if (my == generation) runSu("echo w 0x0b > " + LED_NODE); });
    }

    @JavascriptInterface public void blink(final int r, final int g, final int b, final int times) {
        final int my = ++generation;
        final int rr = clamp(r), gg = clamp(g), bb = clamp(b);
        io.execute(() -> {
            for (int i = 0; i < Math.max(1, times) && my == generation; i++) {
                writeRgb(rr, gg, bb);
                sleep(450);
                if (my != generation) return;
                writeRgb(0, 0, 0);
                sleep(300);
            }
            if (my == generation) writeRgb(lastR, lastG, lastB);
        });
    }

    private void solid(final int r, final int g, final int b) {
        final int my = ++generation;
        lastR = r; lastG = g; lastB = b;
        io.execute(() -> { if (my == generation) writeRgb(r, g, b); });
    }

    private void writeRgb(int r, int g, int b) {
        if (CUSTOM_RGB_SUPPORTED) {
            runSu(String.format(Locale.US, "echo w 0x66%02x%02x%02x > %s", r, g, b, LED_NODE));
            return;
        }

        if (r == 0 && g == 0 && b == 0) {
            runSu("echo w 0x00 > " + LED_NODE);
            return;
        }

        int code;
        if (r >= g && r >= b) {
            code = 0x04; // Red (occupied)
        } else if (g >= r && g >= b) {
            code = 0x05; // Green (available)
        } else {
            code = 0x06; // Blue
        }

        runSu(String.format(Locale.US, "echo w 0x%02x > %s", code, LED_NODE));
    }

    private void runSu(String command) {
        try {
            Process pDirect = new ProcessBuilder("sh", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            drainStream(pDirect);
            int codeDirect = pDirect.waitFor();
            Log.d(TAG, "direct sh exit=" + codeDirect + " cmd=" + command);
            if (codeDirect == 0) return;
        } catch (Exception e) {
            Log.w(TAG, "direct sh failed: " + command, e);
        }

        Process process = null;
        DataOutputStream os = null;
        try {
            process = Runtime.getRuntime().exec("su");
            os = new DataOutputStream(process.getOutputStream());
            os.writeBytes(command + "\nexit\n");
            os.flush();
            drainStream(process);
            int codeSu = process.waitFor();
            Log.d(TAG, "su stdin exit=" + codeSu + " cmd=" + command);
        } catch (Exception e) {
            Log.e(TAG, "LED write failed: " + command, e);
        } finally {
            try { if (os != null) os.close(); } catch (Exception ignored) { }
            if (process != null) process.destroy();
        }
    }

    private static void drainStream(Process p) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            while (reader.readLine() != null) {
                // drain output to prevent buffer blocking
            }
        } catch (Exception ignored) { }
    }

    private static int clamp(int v) { return Math.max(0, Math.min(255, v)); }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }
}