/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/message/CertInfoTxMessage.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.keks.message;

import com.harmonichq.g7.keks.Plugin;

/**
 * JamOrHam
 */

public class CertInfoTxMessage extends BaseMessage {

    public static final byte opcode = 0x0b;

    public static byte[] expectMyCert(final Plugin plugin, final int which) {
        final var p = new CertInfoTxMessage();
        final var c = plugin.getContext();
        p.init(opcode, 6);
        p.data.put((byte) which);
        p.data.putInt(which == 0 ? c.getPartA().length : c.getPartB().length);
        return p.getByteSequence();
    }

    public static byte[] expectMyCert1(final Plugin plugin) {
        return expectMyCert(plugin, 0);
    }

    public static byte[] expectMyCert2(final Plugin plugin) {
        return expectMyCert(plugin, 1);
    }
}