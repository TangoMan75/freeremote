package fr.tangoman.freeremote;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Small DER/X.509 helper that creates the self-signed client certificate used
 * by the Android TV Remote v2 pairing protocol.
 */
final class Der {

    private static final String OID_SHA256_WITH_RSA = "1.2.840.113549.1.1.11";
    private static final String OID_RSA_ENCRYPTION = "1.2.840.113549.1.1.1";
    private static final String OID_COMMON_NAME = "2.5.4.3";

    private Der() {
    }

    static X509Certificate selfSignedCertificate(PrivateKey privateKey,
                                                 PublicKey publicKey,
                                                 String commonName) throws Exception {
        if (!(publicKey instanceof RSAPublicKey)) {
            throw new IllegalArgumentException("RSA public key required");
        }

        byte[] algorithm = algorithmIdentifier(OID_SHA256_WITH_RSA);
        byte[] name = name(commonName);
        byte[] validity = validity();
        byte[] subjectPublicKeyInfo = subjectPublicKeyInfo((RSAPublicKey) publicKey);

        byte[] tbs = sequence(
                explicit(0, integer(BigInteger.valueOf(2))),
                integer(BigInteger.valueOf(System.currentTimeMillis())),
                algorithm,
                name,
                validity,
                name,
                subjectPublicKeyInfo
        );

        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(privateKey);
        signer.update(tbs);
        byte[] signature = signer.sign();

        byte[] certificate = sequence(tbs, algorithm, bitString(signature));
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        return (X509Certificate) factory.generateCertificate(new ByteArrayInputStream(certificate));
    }

    private static byte[] validity() {
        SimpleDateFormat format = new SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        String notBefore = format.format(new Date(System.currentTimeMillis() - 86_400_000L));
        // UTCTime only supports years through 2049.
        String notAfter = "491231235959Z";
        return sequence(utcTime(notBefore), utcTime(notAfter));
    }

    private static byte[] subjectPublicKeyInfo(RSAPublicKey key) {
        byte[] rsaKey = sequence(
                integer(key.getModulus()),
                integer(key.getPublicExponent())
        );
        return sequence(algorithmIdentifier(OID_RSA_ENCRYPTION), bitString(rsaKey));
    }

    private static byte[] name(String commonName) {
        byte[] attribute = sequence(oid(OID_COMMON_NAME), utf8(commonName));
        return sequence(set(attribute));
    }

    private static byte[] algorithmIdentifier(String oid) {
        return sequence(oid(oid), nullValue());
    }

    private static byte[] sequence(byte[]... parts) {
        return tlv(0x30, concat(parts));
    }

    private static byte[] set(byte[]... parts) {
        return tlv(0x31, concat(parts));
    }

    private static byte[] explicit(int tagNumber, byte[] content) {
        return tlv(0xA0 | tagNumber, content);
    }

    private static byte[] integer(BigInteger value) {
        return tlv(0x02, value.toByteArray());
    }

    private static byte[] utf8(String value) {
        return tlv(0x0C, value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] utcTime(String value) {
        return tlv(0x17, value.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] nullValue() {
        return new byte[]{0x05, 0x00};
    }

    private static byte[] bitString(byte[] value) {
        byte[] content = new byte[value.length + 1];
        content[0] = 0;
        System.arraycopy(value, 0, content, 1, value.length);
        return tlv(0x03, content);
    }

    private static byte[] oid(String dotted) {
        String[] parts = dotted.split("\\.");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int first = Integer.parseInt(parts[0]);
        int second = Integer.parseInt(parts[1]);
        out.write(first * 40 + second);
        for (int i = 2; i < parts.length; i++) {
            long value = Long.parseLong(parts[i]);
            writeBase128(out, value);
        }
        return tlv(0x06, out.toByteArray());
    }

    private static void writeBase128(ByteArrayOutputStream out, long value) {
        int count = 1;
        long temp = value;
        while (temp > 0x7F) {
            temp >>>= 7;
            count++;
        }
        for (int i = count - 1; i >= 0; i--) {
            int b = (int) ((value >>> (7 * i)) & 0x7F);
            if (i != 0) {
                b |= 0x80;
            }
            out.write(b);
        }
    }

    private static byte[] tlv(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        writeLength(out, content.length);
        out.write(content, 0, content.length);
        return out.toByteArray();
    }

    private static void writeLength(ByteArrayOutputStream out, int length) {
        if (length < 0x80) {
            out.write(length);
            return;
        }
        int bytes = 1;
        int temp = length;
        while (temp > 0xFF) {
            temp >>>= 8;
            bytes++;
        }
        out.write(0x80 | bytes);
        for (int i = bytes - 1; i >= 0; i--) {
            out.write((length >>> (8 * i)) & 0xFF);
        }
    }

    private static byte[] concat(byte[]... parts) {
        int length = 0;
        for (byte[] part : parts) {
            length += part.length;
        }
        byte[] result = new byte[length];
        int offset = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, result, offset, part.length);
            offset += part.length;
        }
        return result;
    }
}
