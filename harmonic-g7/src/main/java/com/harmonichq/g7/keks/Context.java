/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/Context.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.keks;

import static java.util.Arrays.fill;
import static com.harmonichq.g7.keks.Config.Get.PREFIX;
import static com.harmonichq.g7.keks.util.Util.arrayAppend;

import org.bouncycastle.util.BigIntegers;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;

import com.harmonichq.g7.keks.util.Log;

/**
 * JamOrHam
 * <p>
 * KEKS context
 */

public class Context {

    public volatile KeyPair keyA;
    public volatile KeyPair KeyB;
    public volatile String password;
    public volatile byte[] passwordBytes;
    public volatile byte[] alice;
    public volatile byte[] bob;
    public volatile byte[] challenge;
    public volatile byte[] savedKey;
    public volatile Packet[] packet = new Packet[4];
    public volatile int sequence;

    private volatile byte[] partA;
    public byte[] getPartA() { return partA; }
    public void setPartA(byte[] v) { partA = v; }
    private volatile byte[] partB;
    public byte[] getPartB() { return partB; }
    public void setPartB(byte[] v) { partB = v; }
    private volatile byte[] partC;
    public byte[] getPartC() { return partC; }
    public void setPartC(byte[] v) { partC = v; }

    public boolean validateParts() {
        return partA != null && partB != null && partC != null && partA.length > 100 && partB.length > 100 && partC.length > 100;
    }

    public void reset() {
        savedKey = null;
        fill(packet, null);
    }

    public void resetIfNotReady() {
        sequence = 0;
        if (savedKey == null && getRound3Packet() == null) {
            reset();
        }
    }

    public byte[] getPasswordBytes() {
        if (password == null) {
            Log.l("Context password not set");
            throw new RuntimeException();
        }
        if (passwordBytes == null) {
            passwordBytes = password.getBytes(StandardCharsets.UTF_8);
            if (password.length() == 6) {
                passwordBytes = arrayAppend(PREFIX.bytes, passwordBytes);
            }
        }
        return passwordBytes;
    }

    public BigInteger getPasswordBigInteger() {
        return BigIntegers.fromUnsignedByteArray(getPasswordBytes());
    }

    public Packet getRound1Packet() {
        return packet[1];
    }

    public Packet getRound2Packet() {
        return packet[2];
    }

    public Packet getRound3Packet() {
        return packet[3];
    }

}
