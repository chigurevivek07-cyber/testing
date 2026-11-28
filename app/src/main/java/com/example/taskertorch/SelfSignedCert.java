package com.example.taskertorch;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.io.ByteArrayInputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Makes a self-signed certificate for this phone. The TV needs a certificate to recognise
 * the phone again after pairing.
 *
 * Android has no built-in way to create one, so the certificate is written by hand in the
 * standard DER format. It copies what the open-source "androidtvremote2" project uses:
 * RSA 2048, SHA-256, serial 1000, valid 10 years, CA=true, and the name as a DNS name.
 * (This is a Java file, not Kotlin, so it can be compiled and checked with OpenSSL on a computer.)
 */
public final class SelfSignedCert {

    public final KeyPair keyPair;
    public final X509Certificate certificate;

    private SelfSignedCert(KeyPair keyPair, X509Certificate certificate) {
        this.keyPair = keyPair;
        this.certificate = certificate;
    }

    public static SelfSignedCert generate(String commonName) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();

        // sha256WithRSAEncryption, parameters NULL
        byte[] sigAlg = seq(concat(
                tlv(0x06, hex("2A864886F70D01010B")),
                tlv(0x05, new byte[0])));

        byte[] name = seq(set(seq(concat(
                tlv(0x06, hex("550403")),                              // commonName
                tlv(0x0C, commonName.getBytes(StandardCharsets.UTF_8))))));  // UTF8String

        long now = System.currentTimeMillis();
        byte[] validity = seq(concat(
                utcTime(new Date(now - 24L * 3600 * 1000)),
                utcTime(new Date(now + 10L * 365 * 24 * 3600 * 1000))));

        // Extensions: BasicConstraints(CA=true, pathLen=0) and SubjectAltName(DNS=name)
        byte[] basicConstraints = seq(concat(
                tlv(0x06, hex("551D13")),
                tlv(0x04, seq(concat(tlv(0x01, new byte[]{(byte) 0xFF}), tlv(0x02, new byte[]{0}))))));
        byte[] subjectAltName = seq(concat(
                tlv(0x06, hex("551D11")),
                tlv(0x04, seq(tlv(0x82, commonName.getBytes(StandardCharsets.US_ASCII))))));
        byte[] extensions = tlv(0xA3, seq(concat(basicConstraints, subjectAltName)));

        byte[] tbs = seq(concat(
                tlv(0xA0, tlv(0x02, new byte[]{2})),                   // version 3
                tlv(0x02, BigInteger.valueOf(1000).toByteArray()),     // serial number
                sigAlg,
                name,                                                  // issuer
                validity,
                name,                                                  // subject (same: self-signed)
                keyPair.getPublic().getEncoded(),                      // SubjectPublicKeyInfo (already DER)
                extensions));

        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(keyPair.getPrivate());
        signature.update(tbs);
        byte[] signed = signature.sign();

        byte[] bitString = new byte[signed.length + 1]; // first byte = 0 unused bits
        System.arraycopy(signed, 0, bitString, 1, signed.length);

        byte[] der = seq(concat(tbs, sigAlg, tlv(0x03, bitString)));

        X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
        return new SelfSignedCert(keyPair, certificate);
    }

    // ---- tiny DER helpers ----

    private static byte[] seq(byte[] content) { return tlv(0x30, content); }

    private static byte[] set(byte[] content) { return tlv(0x31, content); }

    private static byte[] tlv(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int length = content.length;
        if (length < 128) {
            out.write(length);
        } else if (length < 256) {
            out.write(0x81);
            out.write(length);
        } else {
            out.write(0x82);
            out.write(length >> 8);
            out.write(length & 0xFF);
        }
        out.write(content, 0, content.length);
        return out.toByteArray();
    }

    private static byte[] utcTime(Date date) {
        SimpleDateFormat format = new SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return tlv(0x17, format.format(date).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.write(part, 0, part.length);
        return out.toByteArray();
    }

    private static byte[] hex(String text) {
        byte[] result = new byte[text.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return result;
    }
}
