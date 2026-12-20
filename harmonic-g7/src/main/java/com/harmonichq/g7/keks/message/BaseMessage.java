/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/message/BaseMessage.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.keks.message;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * JamOrHam
 */

public class BaseMessage {

    public ByteBuffer data;
    public volatile byte[] byteSequence;

    protected void init(final byte opcode, final int length) {
        data = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        data.put(opcode);
        if (length == 1) {
            getByteSequence();
        }
    }
    public byte[] getByteSequence() {
        return byteSequence = data.array();
    }

}
