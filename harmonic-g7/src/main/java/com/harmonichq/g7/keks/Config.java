/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/Config.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.keks;

import static com.harmonichq.g7.keks.util.Util.hexStringToByteArray;

/**
 * JamOrHam
 *
 * KEKS configuration
 */

public class Config {
    private static final byte[] REFERENCE_B = hexStringToByteArray("1A808807F7E953C754A02E0D3C51FA2D2ED3D7699430A51D910D4FBCBA3EEF2F");
    private static final byte[] ALICE_B = hexStringToByteArray("36C69656E647");
    private static final byte[] BOB_B = hexStringToByteArray("375627675627");
    private static final byte[] CMD1 = new byte[]{0x0A};
    private static final byte[] TIME_EXTENDEDB = new byte[]{0x06, 0x19};
    private static final byte[] TIME_EXTENDED2B = new byte[]{(byte) 0xFF, 0x06, 0x01};
    private static final byte[] TIME_EXTENDED3B = new byte[]{0x06, 0x00};
    private static final byte[] PREFIX_B = new byte[]{0x30, 0x30};
    private static final byte[] ONE_GET_DATA_4E_CMD = new byte[]{0x4e, 0x0a, (byte)0xa9};
    private static final byte[] GET_DATA_4E_CMD = new byte[]{0x4e};
    private static final byte[] CHALLENGE_OUTB = new byte[]{0x0d, 0x00, 0x02};

    public enum Get {
        TIME_EXTENDED(TIME_EXTENDEDB),
        TIME_EXTENDED2(TIME_EXTENDED2B),
        TIME_EXTENDED3(TIME_EXTENDED3B),
        PREFIX(PREFIX_B),
        KEYCMD(CMD1),
        ALICE(ALICE_B),
        BOB(BOB_B),
        REFERENCE(REFERENCE_B),
        GETDATA(ONE_GET_DATA_4E_CMD),
        GETDATA2(GET_DATA_4E_CMD),
        CHALLENGE_OUT(CHALLENGE_OUTB);

        public final byte[] bytes;
        Get(byte[] bytes) {
            this.bytes = bytes;
        }

    }

}
