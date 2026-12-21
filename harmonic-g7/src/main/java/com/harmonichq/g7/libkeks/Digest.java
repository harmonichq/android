/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/libkeks/Digest.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.libkeks;



/**
 * JamOrHam
 */

public class Digest {

    private byte[] store = new byte[0];
    private final byte[] destination;
    public Digest(byte[] destination) { this.destination = destination; }

    public void update(byte[] data) {
        final var n = new byte[store.length + data.length];
        System.arraycopy(data, 0, n,  store.length, data.length);
        System.arraycopy(store, 0, n, 0, store.length);
        store = n;
    }

    public void doFinal() {
        final var result = SHA256.hash(store);
        System.arraycopy(result, 0, destination, 0, destination.length);
    }
}
