package dev.qp.zoom;

import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** Records a root logcat while you take photos, keeps what matters and saves it to Downloads. */
final class LogCollector {
    static final String CAMERA = "com.sec.android.app.camera";
    private static final int MAX_LINES = 300_000;
    private static final long MAX_MS = 10 * 60 * 1000;
    // Other processes that take part in a shot, and crashes anywhere.
    private static final Pattern OTHER = Pattern.compile(
            "(?i)unihal|camx|arcsoft|ArcSR|samsung\\.hardware\\.camera|cameraserver|camera\\.provider"
                    + "|AndroidRuntime|FATAL EXCEPTION|am_crash|am_proc_died|ZoomMod|LSPosed|Xposed");

    private static final List<String> lines = new ArrayList<>();
    private static final Set<String> pids = ConcurrentHashMap.newKeySet();
    private static Process process;
    private static volatile boolean running;
    private static long startedAt;
    private static int total;

    private LogCollector() {
    }

    static boolean isRunning() {
        return running;
    }

    static int keptLines() {
        synchronized (LogCollector.class) {
            return lines.size();
        }
    }

    private static volatile boolean starting;

    /** Returns null on success, else a message. Never blocks for more than about a minute. */
    static String start() {
        if (running) return null;
        if (starting) return "Already starting, wait a moment.";
        starting = true;
        try {
            String id;
            try {
                id = run("id", 30000); // the root manager may be asking the user to allow it
            } catch (Exception e) {
                return "Root did not answer within 30 s. Open your root manager (Magisk or KernelSU), "
                        + "allow this app (Samsung Camera Zoom) and try again. " + e;
            }
            if (!id.contains("uid=0")) return "Root was refused or unavailable: " + id.trim();
            try {
                run("logcat -c", 10000);
            } catch (Exception ignored) {
            }
            synchronized (LogCollector.class) {
                lines.clear();
            }
            pids.clear();
            total = 0;
            refreshPids();
            Process p;
            try {
                p = new ProcessBuilder("su", "-c", "logcat -b all -v threadtime")
                        .redirectErrorStream(true).start();
                p.getOutputStream().close();
            } catch (Exception e) {
                return "Could not start logcat: " + e;
            }
            process = p;
            startedAt = System.currentTimeMillis();
            running = true;
            new Thread(() -> read(p), "zoommod-log").start();
            new Thread(() -> {
                while (running) {
                    try {
                        Thread.sleep(3000);
                        refreshPids();
                    } catch (Exception ignored) {
                    }
                }
            }, "zoommod-pids").start();
            return null;
        } finally {
            starting = false;
        }
    }

    /** Runs a command as root with a time limit and returns its output. */
    private static String run(String command, long timeoutMs) throws Exception {
        Process p = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
        p.getOutputStream().close(); // some su programs wait for input otherwise
        if (!p.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            p.destroyForcibly();
            throw new java.util.concurrent.TimeoutException("timed out: " + command);
        }
        StringBuilder out = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String l;
            while ((l = r.readLine()) != null) out.append(l).append('\n');
        }
        return out.toString();
    }

    private static void refreshPids() {
        try {
            String out = run("pidof " + CAMERA, 5000).trim();
            for (String s : out.split("\\s+")) if (s.matches("\\d+")) pids.add(s);
        } catch (Exception ignored) {
        }
    }

    private static boolean keep(String line) {
        if (line.length() < 30) return false;
        if (line.contains("InsetsController") || line.contains("mWNT:") || line.contains("ViewRootImpl")) return false;
        String s = line.substring(Math.min(19, line.length())).trim();
        int space = s.indexOf(' ');
        if (space > 0 && pids.contains(s.substring(0, space))) return true;
        return OTHER.matcher(line).find();
    }

    private static void read(Process p) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()), 1 << 16)) {
            String line;
            while (running && (line = r.readLine()) != null) {
                total++;
                if (keep(line)) {
                    synchronized (LogCollector.class) {
                        if (lines.size() < MAX_LINES) lines.add(line);
                    }
                }
                if (System.currentTimeMillis() - startedAt > MAX_MS) running = false;
            }
        } catch (Exception ignored) {
        }
    }

    /** Stops the capture and saves the file; returns its name, or a message starting with "Failed". */
    static String stopAndSave(Context c) {
        running = false;
        try {
            run("pkill -f '[l]ogcat -b all -v threadtime'", 5000);
        } catch (Exception ignored) {
        }
        if (process != null) process.destroyForcibly();
        String name = "ZoomMod-log-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt";
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            Uri uri = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) return "Failed: could not create the file";
            try (OutputStream out = c.getContentResolver().openOutputStream(uri)) {
                out.write(header(c).getBytes(StandardCharsets.UTF_8));
                synchronized (LogCollector.class) {
                    for (String l : lines) out.write((l + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Exception e) {
            return "Failed: " + e;
        }
        return name;
    }

    private static String header(Context c) {
        StringBuilder b = new StringBuilder("=== ZoomMod debug log ===\n");
        b.append("device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        b.append("android: ").append(Build.VERSION.RELEASE).append(" sdk ").append(Build.VERSION.SDK_INT)
                .append(" patch ").append(Build.VERSION.SECURITY_PATCH).append('\n');
        b.append("build: ").append(Build.FINGERPRINT).append('\n');
        b.append("camera app: ").append(version(c, CAMERA)).append('\n');
        b.append("module: ").append(version(c, c.getPackageName())).append('\n');
        b.append("settings:\n");
        try {
            for (Map.Entry<String, ?> e : c.getSharedPreferences(SettingsActivity.PREFS, Context.MODE_PRIVATE)
                    .getAll().entrySet()) {
                b.append("  ").append(e.getKey()).append(" = ").append(e.getValue()).append('\n');
            }
        } catch (Exception e) {
            b.append("  (unreadable: ").append(e).append(")\n");
        }
        b.append("camera pids seen: ").append(pids).append('\n');
        b.append("lines read: ").append(total).append(", kept: ").append(lines.size()).append('\n');
        b.append("duration: ").append((System.currentTimeMillis() - startedAt) / 1000).append(" s\n");
        b.append("==========================\n");
        return b.toString();
    }

    private static String version(Context c, String pkg) {
        try {
            PackageInfo i = c.getPackageManager().getPackageInfo(pkg, 0);
            return i.versionName + " (" + i.getLongVersionCode() + ")";
        } catch (Exception e) {
            return "unknown";
        }
    }
}
