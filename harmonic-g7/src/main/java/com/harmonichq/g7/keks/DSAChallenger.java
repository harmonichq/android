/*
 * From xDrip+ (NightscoutFoundation/xDrip), libkeks/src/main/java/jamorham/keks/DSAChallenger.java, at commit 0c90cd2.
 * Modified by Harmonic.
 * Copyright JamOrHam and xDrip contributors.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7.keks;

import static org.bouncycastle.asn1.ASN1Sequence.getInstance;
import static org.bouncycastle.util.BigIntegers.asUnsignedByteArray;
import static com.harmonichq.g7.keks.util.Util.arrayAppend;

import org.bouncycastle.asn1.ASN1InputStream;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.ASN1Sequence;
import org.bouncycastle.jcajce.provider.asymmetric.ec.SignatureSpi;

import java.security.PrivateKey;
import java.security.SignatureException;

import com.harmonichq.g7.keks.util.Log;

/**
 * JamOrHam
 */

public class DSAChallenger extends SignatureSpi.ecDSA256.ecDSA256 {

    private static final int BYTES_PER_INTEGER = 32;
    private final PrivateKey key;
    public DSAChallenger(PrivateKey key) { this.key = key; }

    public byte[] response(final byte[] challenge) {
        try {
            engineInitSign(key);
            engineUpdate(challenge);
            return sequenceToBytes(ASN1Sequence.getInstance(new ASN1InputStream(engineSign())
                    .readObject()), 2);
        } catch (Exception e) {
           Log.l("Exception in challenger response: " + e);
        }
        return null;
    }

    public void engineUpdate(final byte[] bytes) throws SignatureException {
        digest.update(bytes, 0, bytes.length);
    }

    private byte[] sequenceToBytes(final ASN1Sequence sequence, final int count) {
        if (sequence.size() < count) return null;
        byte[] reply = new byte[0];
        for (int i = 0; i < count; i++) {
            final var o = sequence.getObjectAt(i);
            if (o != null) {
                reply = arrayAppend(reply, asUnsignedByteArray(BYTES_PER_INTEGER,
                        ((ASN1Integer) o).getPositiveValue()));
            } else {
                return null;
            }
        }
        return reply;
    }

}
