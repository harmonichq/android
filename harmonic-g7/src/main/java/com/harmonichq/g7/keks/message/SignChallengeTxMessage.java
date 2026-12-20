/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/message/SignChallengeTxMessage.java, at commit 0c90cd2.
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

public class SignChallengeTxMessage extends BaseMessage {

    byte opcode = 0x0c;
    byte[] challengeHash;

    public SignChallengeTxMessage(byte[] challenge) {
        challengeHash = challenge;
        data = ByteBuffer.allocate(17);
        data.put(opcode);
        data.put(challengeHash);
        byteSequence = data.array();
    }

    public SignChallengeTxMessage() {
        this(getRandomKey());
    }

}
