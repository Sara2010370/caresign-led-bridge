package com.careinn.caresign;

import android.util.Log;
import android.webkit.JavascriptInterface;

import java.io.DataOutputStream;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * JavaScript <-> LED bridge.
 *
 * Exposed to the web page as  window.CareSignLed  (see MainActivity).
 * The CareSign web app ALREADY calls:
 *     window.CareSignLed.occupied();    // room occupied  -> RED
 *     window.CareSignLed.available();   // room available -> GREEN
 * and you can also call from the page:
 *     CareSignLed.setColor(0, 196, 211);   // any RGB (0-255), e.g. Dallah teal
 *     CareSignLed.blink(0, 196, 211, 3);   // blink 3 times, then go back to the last steady colour
 *     CareSignLed.rainbow();               // built-in 7-colour flashing
 *     CareSignLed.off();
 *
 * Hardware: 10.1" WA series (RK3288) LED controller, per "10.1 User Manual LED Control Interface":
 *     echo w 0x04 > /sys/devices/platform/led_con_h/zigbee_reset      (0x04 red, 0x05 blue, 0x06 green, 0x0b 7-colour flashing)
 *     echo w 0x66RRGGBB > /sys/devices/platform/led_con_h/zigbee_reset (custom RGB, each 00-FF)
 */
public class LedBridge {
    private static final String TAG = "CareSignLed";
    private static final String LED_NODE = "/sys/devices/platform/led_con_h/zigbee_reset";

    /** true  = use the custom RGB code 0x66RRGGBB (any colour).
     *  false = old firmware without custom RGB: only the preset codes (red / green / blue / rainbow). */
    private static final boolean CUSTOM_RGB_SUPPORTED = true;

    private final ExecutorService io = Executors.newSingleThreadExecutor(); // keeps LED writes in order
    private volatile int generation = 0;                                    // bumping it cancels a running blink
    private int lastR = 0, lastG = 255, lastB = 0;                          // last steady colour (starts green)

    // ------------------------------------------------------------------ called from the web page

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

    /** Blink (r,g,b) `times` times, then restore the last steady colour. */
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

    // ------------------------------------------------------------------ internals

    private void solid(final int r, final int g, final int b) {
        final int my = ++generation;
        lastR = r; lastG = g; lastB = b;
        io.execute(() -> { if (my == generation) writeRgb(r, g, b); });
    }

    private void writeRgb(int r, int g, int b) {
        if (CUSTOM_RGB_SUPPORTED) {
            runSu(String.format(Locale.US, "echo w 0x66%02x%02x%02x > %s", r, g, b, LED_NODE));
        } else if (r == 0 && g == 0 && b == 0) {
            Log.w(TAG, "No 'off' preset known for this firmware");
        } else {
            int code = (r >= g && r >= b) ? 0x04 : (g >= b ? 0x06 : 0x05); // nearest of red / green / blue
            runSu(String.format(Locale.US, "echo w 0x%02x > %s", code, LED_NODE));
        }
    }

    /** Direct sh first (node is world-writable), then su via stdin without -c. */
    private void runSu(String command) {
        try {
            Process pDirect = new ProcessBuilder("sh", "-c", command)
                    .redirectErrorStream(true)
                    .start();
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
            int codeSu = process.waitFor();
            Log.d(TAG, "su stdin exit=" + codeSu + " cmd=" + command);
        } catch (Exception e) {
            Log.e(TAG, "LED write failed: " + command, e);
        } finally {
            try { if (os != null) os.close(); } catch (Exception ignored) { }
            if (process != null) process.destroy();
        }
    }

    private static int clamp(int v) { return Math.max(0, Math.min(255, v)); }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }
}