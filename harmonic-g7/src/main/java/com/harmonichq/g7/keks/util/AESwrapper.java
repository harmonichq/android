/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/util/AESwrapper.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.keks.util;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;


/**
 * JamOrHam
 */

public class AESwrapper {

    private final byte[] key;
    public AESwrapper(byte[] key) { this.key = key; }

    public byte[] aes(final byte[] plaintext) {
        try {
            final var aesCipher = Cipher.getInstance("AES/ECB/NoPadding");
            final var secretKeySpec = new SecretKeySpec(key, "AES");
            aesCipher.init(Cipher.ENCRYPT_MODE, secretKeySpec);
            return aesCipher.doFinal(plaintext, 0, plaintext.length);
        } catch (Exception e) {
            return null;
        }
    }

}
