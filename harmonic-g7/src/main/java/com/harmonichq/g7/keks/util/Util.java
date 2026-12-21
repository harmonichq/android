/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/util/Util.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.keks.util;


import static java.lang.System.arraycopy;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Arrays;


/**
 * JamOrHam
 *
 * Generic utility methods
 */

public class Util {

    public static byte[] arrayAppend(byte[] existing, byte[] addon) {
        final var newLength = existing.length + addon.length;
        final var bigger = Arrays.copyOf(existing, newLength);
        arraycopy(addon, 0, bigger, existing.length, addon.length);
        return bigger;
    }

    public static byte[] arrayReduce(byte[] existing, final int length) {
        if (existing == null) return null;
        final var dest = new byte[length];
        arraycopy(existing, 0, dest, 0, length);
        return dest;
    }

    public static byte[] hexStringToByteArray(String str) {
        try {
            str = str.toUpperCase().trim();
            if (str.length() == 0) return null;
            final int len = str.length();
            byte[] data = new byte[len / 2];
            for (int i = 0; i < len; i += 2) {
                data[i / 2] = (byte) ((Character.digit(str.charAt(i + 1), 16) << 4) + Character.digit(str.charAt(i), 16));
            }
            return data;
        } catch (Exception e) {
            return null;
        }
    }

    public static byte[] intToByteArray(final int value) {
        return ByteBuffer.allocate(4).putInt(value).array();
    }

    public static byte[] getRandomKey() {
        final var keybytes = new byte[16];
        final var sr = new SecureRandom();
        sr.nextBytes(keybytes);
        return keybytes;
    }

}
