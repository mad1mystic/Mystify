package com.mystify.core;

import android.content.pm.PackageManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import rikka.shizuku.Shizuku;

/**
 * Force-stop backends, in preference order:
 *
 *   1. Shizuku (shell identity; no root prompt after the first grant)
 *   2. root (`su -c ...`)
 *
 * Both run `am force-stop <package>`. All calls block on the caller thread;
 * MainActivity invokes them from a single background executor.
 */
public final class Privilege {

    public static final int REQUEST_CODE = 4242;
    private static final String TAG = "MystifyPriv";
    private static final long TIMEOUT_SECONDS = 15L;

    private static Boolean rootAvailable;

    private Privilege() {
    }

    public static boolean shizukuAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean shizukuGranted() {
        try {
            return shizukuAlive()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void requestShizuku() {
        try {
            if (shizukuAlive() && !shizukuGranted()) {
                Shizuku.requestPermission(REQUEST_CODE);
            }
        } catch (Throwable ignored) {
            // No Shizuku manager / binder vanished; nothing to request.
        }
    }

    /** Cached root probe result without probing: -1 unknown, 0 no, 1 yes. */
    public static int rootState() {
        Boolean root = rootAvailable;
        if (root == null) {
            return -1;
        }
        return root ? 1 : 0;
    }

    /** Probes `su` once and caches the result. May show the root prompt. */
    public static synchronized boolean isRootAvailable() {
        if (rootAvailable != null) {
            return rootAvailable;
        }
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", "id")
                    .redirectErrorStream(true)
                    .start();
            final StringBuilder output = new StringBuilder();
            final Process proc = process;
            Thread drain = new Thread(new Runnable() {
                @Override
                public void run() {
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(proc.getInputStream()))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            synchronized (output) {
                                output.append(line).append('\n');
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
            drain.setDaemon(true);
            drain.start();

            boolean exited = waitForExit(process);
            if (!exited) {
                process.destroy();
                rootAvailable = Boolean.FALSE;
                return false;
            }
            drain.join(1000);
            boolean ok;
            synchronized (output) {
                ok = process.exitValue() == 0 && output.toString().contains("uid=0");
            }
            rootAvailable = ok;
            return ok;
        } catch (Throwable t) {
            rootAvailable = Boolean.FALSE;
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    /** Returns true only when the force-stop command exited successfully. */
    public static boolean forceStop(String packageName) {
        String command = "am force-stop " + packageName;
        if (shizukuGranted()) {
            return runShizuku(command);
        }
        if (isRootAvailable()) {
            return runRoot(command);
        }
        return false;
    }

    private static boolean runShizuku(String command) {
        Process process = null;
        try {
            // Shizuku 13 keeps newProcess private; reflection is the only way
            // to spawn a shell without shipping a UserService + AIDL.
            Method newProcess = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            newProcess.setAccessible(true);
            process = (Process) newProcess.invoke(null,
                    new String[]{"sh", "-c", command}, null, null);
            if (process == null) {
                return false;
            }
            drain(process);
            boolean exited = waitForExit(process);
            if (!exited) {
                process.destroy();
                return false;
            }
            return process.exitValue() == 0;
        } catch (Throwable t) {
            Log.w(TAG, "Shizuku force-stop failed", t);
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    private static boolean runRoot(String command) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            drain(process);
            boolean exited = waitForExit(process);
            if (!exited) {
                process.destroy();
                return false;
            }
            return process.exitValue() == 0;
        } catch (Throwable t) {
            Log.w(TAG, "root force-stop failed", t);
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    /**
     * ShizukuRemoteProcess.exitValue() throws IllegalArgumentException while
     * the remote process is still alive, and Process.waitFor(timeout) only
     * handles IllegalThreadStateException, so poll the exit code ourselves.
     */
    private static boolean waitForExit(Process process) {
        long deadline = System.currentTimeMillis() + TIMEOUT_SECONDS * 1000L;
        while (System.currentTimeMillis() < deadline) {
            try {
                process.exitValue();
                return true;
            } catch (IllegalArgumentException stillRunning) {
                try {
                    Thread.sleep(50L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }

    private static void drain(final Process process) {
        readAsync(process.getInputStream());
        readAsync(process.getErrorStream());
    }

    private static void readAsync(final InputStream stream) {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(stream))) {
                    while (reader.readLine() != null) {
                        // Drain so am / su cannot block on a full pipe.
                    }
                } catch (Throwable ignored) {
                }
            }
        });
        thread.setDaemon(true);
        thread.start();
    }
}
