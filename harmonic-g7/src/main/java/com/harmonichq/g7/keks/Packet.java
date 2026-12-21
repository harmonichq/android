/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/Packet.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.keks;

import static org.bouncycastle.util.BigIntegers.asUnsignedByteArray;
import static org.bouncycastle.util.BigIntegers.fromUnsignedByteArray;
import static com.harmonichq.g7.keks.Curve.FIELD_SIZE;
import static com.harmonichq.g7.keks.Curve.PACKET_SIZE;
import static com.harmonichq.g7.keks.JECPoint.pointFromBytes;

import org.bouncycastle.math.ec.ECPoint;

import java.math.BigInteger;
import java.nio.ByteBuffer;

import com.harmonichq.g7.keks.util.ByteArrayHashMap;

/**
 * JamOrHam
 *
 * Data packet serialization
 */

public class Packet {

    BigInteger hash;
    ECPoint publicKeyPoint1;
    ECPoint publicKeyPoint2;
    public Packet(BigInteger hash, ECPoint publicKeyPoint1, ECPoint publicKeyPoint2) { this.hash = hash; this.publicKeyPoint1 = publicKeyPoint1; this.publicKeyPoint2 = publicKeyPoint2; }
    public BigInteger getHash() { return hash; }
    public ECPoint getPublicKeyPoint1() { return publicKeyPoint1; }
    public ECPoint getPublicKeyPoint2() { return publicKeyPoint2; }

    public Packet(final ByteArrayHashMap bhm) {
        this(fromUnsignedByteArray(bhm.mget(HBYTES1_ID)),
                pointFromBytes(bhm.mget(POINT1X_ID), bhm.mget(POINT1Y_ID)),
                pointFromBytes(bhm.mget(POINT2X_ID), bhm.mget(POINT2Y_ID)));
    }

    public static final int POINT1X_ID = 28082;
    public static final int POINT1Y_ID = 37603;
    public static final int POINT2X_ID = 54247;
    public static final int POINT2Y_ID = 40255;
    public static final int HBYTES1_ID = 65535;

    private static final int[] ID_LIST = {POINT1X_ID, POINT1Y_ID, POINT2X_ID, POINT2Y_ID, HBYTES1_ID};

    public static Packet parse(final byte[] packet) {
        if (packet.length < PACKET_SIZE) return null;
        final var bhm = new ByteArrayHashMap();
        final var buf = ByteBuffer.wrap(packet);
        for (final var id : ID_LIST) {
            buf.get(bhm.mget(id));
        }
        return new Packet(bhm);
    }

    public byte[] output() {
        final var packet = ByteBuffer.allocate(PACKET_SIZE);
        packet.put(new JECPoint(getPublicKeyPoint1()).toBytes());
        packet.put(new JECPoint(getPublicKeyPoint2()).toBytes());
        packet.put(asUnsignedByteArray(FIELD_SIZE, getHash()));
        final var array = packet.array();
        if (array.length != PACKET_SIZE) {
            throw new RuntimeException("Invalid size");
        }
        return array;
    }

}
