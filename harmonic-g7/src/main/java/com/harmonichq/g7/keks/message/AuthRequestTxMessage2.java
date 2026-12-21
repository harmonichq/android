/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/message/AuthRequestTxMessage2.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.keks.message;


import static com.harmonichq.g7.keks.util.Util.getRandomKey;

import java.nio.ByteBuffer;

/**
 * JamOrHam
 */

public class AuthRequestTxMessage2 extends BaseMessage {
    public final byte opcode = 0x02;

    public byte[] singleUseToken;
    private static final byte endByteStd = 0x2;

    public AuthRequestTxMessage2(int token_size) {
        this(token_size, endByteStd);
    }

    public AuthRequestTxMessage2(int token_size, int slot) {
        init(opcode, token_size + 2);
        final byte[] randomBytes = getRandomKey();
        final ByteBuffer bb = ByteBuffer.allocate(token_size);
        bb.put(randomBytes, 0, token_size);
        singleUseToken = bb.array();
        data.put(singleUseToken);
        data.put((byte) slot);
        byteSequence = data.array();
    }
}
