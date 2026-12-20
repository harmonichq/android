/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/util/ByteArrayHashMap.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.keks.util;

import static com.harmonichq.g7.keks.Curve.FIELD_SIZE;

import java.util.HashMap;


/**
 * JamOrHam
 */

public class ByteArrayHashMap extends HashMap<Integer, byte[]> {

    public byte[] mget(Integer key) {
        final var v = super.get(key);
        if (v == null) {
            super.put(key, new byte[FIELD_SIZE]);
            return super.get(key);
        }
        return v;
    }

}
