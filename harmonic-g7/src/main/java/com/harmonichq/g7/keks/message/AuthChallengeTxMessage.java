/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/message/AuthChallengeTxMessage.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.keks.message;

import java.nio.ByteBuffer;

/**
 * JamOrHam
 */

public class AuthChallengeTxMessage extends BaseMessage {
    byte opcode = 0x04;
    byte[] challengeHash;

    public AuthChallengeTxMessage(byte[] challenge) {
        challengeHash = challenge;
        data = ByteBuffer.allocate(9);
        data.put(opcode);
        data.put(challengeHash);
        byteSequence = data.array();
    }
}