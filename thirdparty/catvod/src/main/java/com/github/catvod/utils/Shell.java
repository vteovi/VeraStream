package com.github.catvod.utils;

import android.util.Log;

public class Shell {

    private static final String TAG = Shell.class.getSimpleName();

    public static void exec(String command) {
        try {
            int code = Runtime.getRuntime().exec(command).waitFor();
            if (code != 0) Log.d(TAG, "Shell command '" + command + "' failed with exit code '" + code + "'");
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}