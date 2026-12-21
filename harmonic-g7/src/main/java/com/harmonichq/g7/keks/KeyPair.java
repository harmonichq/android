/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/KeyPair.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.keks;


import static com.harmonichq.g7.keks.Curve.curveSpec;

import org.bouncycastle.asn1.pkcs.PrivateKeyInfo;
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import org.bouncycastle.jcajce.provider.asymmetric.ec.BCECPrivateKey;
import org.bouncycastle.jcajce.provider.asymmetric.ec.BCECPublicKey;
import org.bouncycastle.jcajce.provider.asymmetric.ec.KeyFactorySpi;
import org.bouncycastle.jcajce.provider.asymmetric.ec.KeyPairGeneratorSpi;
import org.bouncycastle.math.ec.ECPoint;

import java.io.IOException;
import java.math.BigInteger;
import java.security.PrivateKey;

import com.harmonichq.g7.keks.util.Log;

/**
 * JamOrHam
 * <p>
 * KeyPair data holder
 */

public class KeyPair {

    public final BigInteger privateKey;
    public final ECPoint publicKey;
    public KeyPair(BigInteger privateKey, ECPoint publicKey) { this.privateKey = privateKey; this.publicKey = publicKey; }
    public BigInteger getPrivateKey() { return privateKey; }
    public ECPoint getPublicKey() { return publicKey; }

    public KeyPair(final byte[] publicBytes, final byte[] privateBytes) throws IOException {
        final var keyFactorySpi = new KeyFactorySpi.EC();
        this.publicKey = ((BCECPublicKey) keyFactorySpi.generatePublic(SubjectPublicKeyInfo.getInstance(publicBytes))).getQ();
        this.privateKey = new BigInteger(((BCECPrivateKey) keyFactorySpi.generatePrivate(PrivateKeyInfo.getInstance(privateBytes))).getD().toString());
    }

    public KeyPair() {
        try {
            final var keyPairGenerator = new KeyPairGeneratorSpi.EC();
            keyPairGenerator.initialize(curveSpec);
            final var keyPair = keyPairGenerator.genKeyPair();
            publicKey = ((BCECPublicKey)keyPair.getPublic()).getQ();
            privateKey = ((BCECPrivateKey)keyPair.getPrivate()).getD();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public KeyPair(byte[][] bytes) throws IOException {
        this(bytes[0], bytes[1]);
    }

    public static KeyPair fromBytes(final byte[][] bytes) {
        try {
            return new KeyPair(bytes[0], bytes[1]);
        } catch (Exception e) {
            Log.l("Failure to generate KeyPair from bytes array");
        }
        return null;
    }

    public static PrivateKey fromBytes(byte[] privateBytes) {
        try {
            final var ecKeyFac = new KeyFactorySpi.EC();
            return ecKeyFac.generatePrivate(PrivateKeyInfo.getInstance(privateBytes));
        } catch (Exception e) {
            Log.l("Failure to generate Key from bytes array");
        }
        return null;
    }

}
