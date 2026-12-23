package com.careinn.caresign;

import android.util.Log;
import android.webkit.JavascriptInterface;

import com.example.elcapi.jnielc;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * JavaScript <-> LED bridge.
 * Exposed to the web page as window.CareSignLed.
 * Uses com.example.elcapi.jnielc + libjnielc.so (RK3288 / PWM LED controller).
 */
public class LedBridge {
    private static final String TAG = "CareSignLed";

    private static final int SEEK_RED   = 0xa1;
    private static final int SEEK_GREEN = 0xa2;
    private static final int SEEK_BLUE  = 0xa3;

    // SDK toggleNextColor uses 0..15; change to 255 only if hardware expects full 8-bit.
    private static final int MAX_CHANNEL_LEVEL = 15;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private volatile int generation = 0;
    private int lastR = 0, lastG = 255, lastB = 0;

    @JavascriptInterface public void occupied()  { solid(255, 0, 0); }
    @JavascriptInterface public void available() { solid(0, 255, 0); }
    @JavascriptInterface public void off()       { solid(0, 0, 0); }

    @JavascriptInterface public void setColor(int r, int g, int b) {
        solid(clampByte(r), clampByte(g), clampByte(b));
    }

    @JavascriptInterface public void rainbow() {
        final int my = ++generation;
        io.execute(() -> {
            if (my != generation) return;
            int[] cycle = {
                MAX_CHANNEL_LEVEL, 0, 0,
                0, MAX_CHANNEL_LEVEL, 0,
                0, 0, MAX_CHANNEL_LEVEL
            };
            for (int i = 0; i < cycle.length && my == generation; i += 3) {
                applyJniRgb(cycle[i], cycle[i + 1], cycle[i + 2], false);
                sleep(450);
            }
            if (my == generation) {
                applyJniRgb(lastR, lastG, lastB, true);
            }
        });
    }

    @JavascriptInterface public void blink(final int r, final int g, final int b, final int times) {
        final int my = ++generation;
        final int rr = clampByte(r), gg = clampByte(g), bb = clampByte(b);
        io.execute(() -> {
            int count = Math.max(1, times);
            for (int i = 0; i < count && my == generation; i++) {
                applyJniRgb(rr, gg, bb, true);
                sleep(450);
                if (my != generation) return;
                applyJniRgb(0, 0, 0, true);
                sleep(300);
            }
            if (my == generation) {
                applyJniRgb(lastR, lastG, lastB, true);
            }
        });
    }

    private void solid(final int r, final int g, final int b) {
        final int my = ++generation;
        lastR = r;
        lastG = g;
        lastB = b;
        io.execute(() -> {
            if (my == generation) {
                applyJniRgb(r, g, b, true);
            }
        });
    }

    private void applyJniRgb(int r, int g, int b, boolean scaleFrom255) {
        int rr = scaleFrom255 ? scaleChannel(r) : clampChannel(r);
        int gg = scaleFrom255 ? scaleChannel(g) : clampChannel(g);
        int bb = scaleFrom255 ? scaleChannel(b) : clampChannel(b);
        try {
            jnielc.seekstart();
            jnielc.ledseek(SEEK_RED, rr);
            jnielc.ledseek(SEEK_GREEN, gg);
            jnielc.ledseek(SEEK_BLUE, bb);
            jnielc.seekstop();
            Log.d(TAG, "jni rgb=(" + rr + "," + gg + "," + bb + ")");
        } catch (Throwable t) {
            Log.e(TAG, "JNI LED call failed", t);
        }
    }

    private static int scaleChannel(int v) {
        int c = clampByte(v);
        if (c == 0) return 0;
        int scaled = Math.round((c * (float) MAX_CHANNEL_LEVEL) / 255f);
        return Math.max(1, Math.min(MAX_CHANNEL_LEVEL, scaled));
    }

    private static int clampChannel(int v) {
        return Math.max(0, Math.min(MAX_CHANNEL_LEVEL, v));
    }

    private static int clampByte(int v) {
        return Math.max(0, Math.min(255, v));
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}