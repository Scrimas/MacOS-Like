// SPDX-License-Identifier: GPL-3.0-or-later
// Saves an app's own icon as <package>.bg.png and <package>.fg.png, its two
// layers, or as <package>.png when it has none (icons older than Android 8).
// The app calls dump(); pull-icons.sh runs main() on the phone, and needs this
// to stay Java: it compiles it with javac alone.
package io.github.scrimas.macoslike;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import java.io.FileOutputStream;
import java.io.OutputStream;

public class IconDump {
    static final int SIZE = 512;
    // launchers show the middle 72dp of an adaptive icon's 108dp layers
    static final int BLEED = SIZE / 4;

    static void draw(Drawable d, Bitmap onto, int bleed) {
        if (d == null) return;
        if (d instanceof BitmapDrawable) {
            // Android enlarges a small icon as it loads it, but not in an app: done
            // here, or the app's tiles would differ from build.sh's
            d = new BitmapDrawable(null, Bitmap.createScaledBitmap(((BitmapDrawable) d).getBitmap(),
                    d.getIntrinsicWidth(), d.getIntrinsicHeight(), true));
        }
        d.setBounds(-bleed, -bleed, SIZE + bleed, SIZE + bleed);
        d.draw(new Canvas(onto));
    }

    static Bitmap canvas() {
        return Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
    }

    static void save(Bitmap b, String file) throws Exception {
        try (OutputStream o = new FileOutputStream(file)) {
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
    }

    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        Class<?> activityThread = Class.forName("android.app.ActivityThread");
        Object thread = activityThread.getMethod("systemMain").invoke(null);
        Context context = (Context) activityThread.getMethod("getSystemContext").invoke(thread);
        PackageManager pm = context.getPackageManager();
        int failed = 0;
        for (int i = 1; i < args.length; i++) {
            try {
                dump(pm, args[i], args[0]);
            } catch (Exception e) {
                System.err.println("FAIL " + args[i] + ": " + e);
                failed = 1;
            }
        }
        System.exit(failed);
    }

    public static void dump(PackageManager pm, String component, String dir) throws Exception {
        ActivityInfo info = pm.getActivityInfo(ComponentName.unflattenFromString(component), 0);
        // from the APK's resources: getActivityIcon() returns the themed icon
        Drawable icon = pm.getResourcesForApplication(info.packageName)
                .getDrawableForDensity(info.getIconResource(), 640, null);
        String file = dir + "/" + info.packageName;
        if (icon instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable layers = (AdaptiveIconDrawable) icon;
            Bitmap bg = canvas(), fg = canvas();
            bg.eraseColor(Color.BLACK);
            draw(layers.getBackground(), bg, BLEED);
            draw(layers.getForeground(), fg, BLEED);
            save(bg, file + ".bg.png");
            save(fg, file + ".fg.png");
        } else {
            Bitmap whole = canvas();
            draw(icon, whole, 0);
            save(whole, file + ".png");
        }
    }
}
