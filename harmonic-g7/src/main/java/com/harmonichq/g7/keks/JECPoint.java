/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/JECPoint.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.keks;

import static org.bouncycastle.util.BigIntegers.fromUnsignedByteArray;
import static com.harmonichq.g7.keks.util.Util.arrayAppend;

import org.bouncycastle.math.ec.ECPoint;


/**
 * JamOrHam
 */

public class JECPoint {

    private final ECPoint point;
    public JECPoint(ECPoint point) { this.point = point; }

    static ECPoint pointFromBytes(final byte[] xBytes, final byte[] yBytes) {
        return (Curve.curve.createPoint(fromUnsignedByteArray(xBytes), fromUnsignedByteArray(yBytes)));
    }

    byte[] toBytes() {
        return arrayAppend(point.getXCoord().getEncoded(), point.getYCoord().getEncoded());
    }
}
