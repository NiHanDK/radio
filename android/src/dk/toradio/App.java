package dk.toradio;

import android.app.Application;
import android.content.Context;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;

/** Writes down why the app crashed, so the next start can show it. Nothing is sent anywhere. */
public class App extends Application {
    static final String VERSION = "1.6";
    static volatile String lastStep = "start"; // what the app was doing

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        final File file = new File(base.getFilesDir(), "crash.txt");
        final Thread.UncaughtExceptionHandler system = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                try {
                    FileOutputStream out = new FileOutputStream(file);
                    out.write(describe(e, lastStep).getBytes("UTF-8"));
                    out.close();
                } catch (Throwable ignored) { }
                if (system != null) system.uncaughtException(t, e);
            }
        });
    }

    /** The error, where it came from, and any underlying cause; short enough for one screenshot. */
    static String describe(Throwable e, String step) {
        StringBuilder b = new StringBuilder("Under: " + step + "\n");
        for (int depth = 0; e != null && depth < 4; e = e.getCause(), depth++) {
            b.append(depth == 0 ? "" : "Årsag: ").append(e).append('\n');
            StackTraceElement[] s = e.getStackTrace();
            for (int i = 0, shown = 0; i < s.length && shown < 9; i++) {
                boolean ours = s[i].getClassName().startsWith("dk.toradio");
                if (i < 4 || ours) {
                    b.append("  ").append(s[i].getClassName().replaceAll(".*\\.", "")).append('.')
                            .append(s[i].getMethodName()).append(':').append(s[i].getLineNumber()).append('\n');
                    shown++;
                }
            }
        }
        return b.toString();
    }

    /** The saved report, or null. Reading it also clears it. */
    static String takeReport(Context c) {
        String found = null;
        try {
            File f = new File(c.getFilesDir(), "crash.txt");
            if (f.exists()) {
                InputStream in = new FileInputStream(f);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                in.close();
                f.delete();
                found = out.toString("UTF-8");
            }
            String exit = lastExit(c); // always called, so the same exit is not reported twice
            if (found == null) found = exit;
        } catch (Throwable ignored) { }
        return found == null ? null : "Radio " + VERSION + "\n" + Build.MANUFACTURER + " " + Build.MODEL
                + ", Android " + Build.VERSION.RELEASE + " (" + Build.VERSION.SDK_INT + ")\n" + found;
    }

    /** Freezes and system-level crashes never reach the handler above; Android 11+ remembers them. */
    private static String lastExit(Context c) throws Exception {
        if (Build.VERSION.SDK_INT < 30) return null;
        android.content.SharedPreferences p = c.getSharedPreferences("diagnostics", Context.MODE_PRIVATE);
        long seen = p.getLong("seen", -1);
        p.edit().putLong("seen", System.currentTimeMillis()).apply();
        if (seen < 0) return null; // first start of this version: ignore what older versions did
        Object am = c.getSystemService(Context.ACTIVITY_SERVICE);
        List<?> exits = (List<?>) am.getClass()
                .getMethod("getHistoricalProcessExitReasons", String.class, int.class, int.class)
                .invoke(am, null, 0, 5);
        for (Object x : exits) {
            long when = (Long) x.getClass().getMethod("getTimestamp").invoke(x);
            int why = (Integer) x.getClass().getMethod("getReason").invoke(x);
            if (when <= seen) break;
            if (why >= 4 && why <= 7 || why == 9)
                return "Lukket af Android: " + (why == 6 ? "appen frøs" : why == 5 ? "systemfejl"
                        : why == 4 ? "nedbrud" : "kode " + why) + "\n"
                        + x.getClass().getMethod("getDescription").invoke(x);
        }
        return null;
    }
}
