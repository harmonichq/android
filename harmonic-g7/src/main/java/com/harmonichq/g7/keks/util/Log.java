/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/util/Log.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.keks.util;

/**
 * JamOrHam
 */

public class Log {

    public static volatile java.util.function.BiConsumer<String, String> sink = null;

    public static void d(final String TAG, final String msg) {
        final java.util.function.BiConsumer<String, String> s = sink;
        if (s != null) s.accept(TAG, msg);
    }

    public static void l(final String msg) {
        d("KEKS-Plugin", msg);
    }
}
