package com.mystify.core;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Debug;

import java.lang.reflect.Method;

/**
 * Tiny Shizuku UserService: runs with shell identity and reads PSS for all
 * requested pids in one ActivityManager call. Calling the same API from the
 * app uid returns zeroed memory info; from this process it returns real PSS.
 */
public class MemUserService extends IMemService.Stub {
    public MemUserService() {
    }

    @Override
    public long[] getProcessMemoryInfo(int[] pids) {
        if (pids == null || pids.length == 0) {
            return new long[0];
        }
        long[] result = new long[pids.length];
        try {
            Context context = currentApplication();
            if (context == null) {
                return result;
            }
            ActivityManager am = (ActivityManager) context.getSystemService(
                    Context.ACTIVITY_SERVICE);
            if (am == null) {
                return result;
            }
            Debug.MemoryInfo[] infos = am.getProcessMemoryInfo(pids);
            if (infos == null) {
                return result;
            }
            for (int i = 0; i < infos.length && i < pids.length; i++) {
                if (infos[i] != null) {
                    result[i] = infos[i].getTotalPss();
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    @Override
    public void destroy() {
        System.exit(0);
    }

    /** Hidden class: this process has no normal Application lifecycle. */
    private static Context currentApplication() {
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Method current = activityThread.getMethod("currentApplication");
            Object app = current.invoke(null);
            return (Context) app;
        } catch (Throwable t) {
            return null;
        }
    }
}
