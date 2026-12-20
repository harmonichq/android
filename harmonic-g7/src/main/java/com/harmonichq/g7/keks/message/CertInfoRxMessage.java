/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/message/CertInfoRxMessage.java, at commit 0c90cd2.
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

public class CertInfoRxMessage extends BaseMessage {

    public static final byte opcode = 0x0b;

    public int getSize() { return size; }
    private int size = -1;
    private int which = -1;
    private int state = 0;

    public boolean valid() {
        return (size > 0 && state == 0 && which >= 0);
    }

    public CertInfoRxMessage(final byte[] packet) {
        data = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN);;
        if (packet.length == 7) {
            if (data.get() == opcode) {
                state = data.get();
                which = data.get();
                size = data.getShort(); // might be an int but just ignore later bytes
            }
        }
    }
}
