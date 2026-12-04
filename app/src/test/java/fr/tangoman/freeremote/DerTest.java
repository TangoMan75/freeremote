package fr.tangoman.freeremote;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.cert.X509Certificate;

/**
 * Exercises the hand-written DER/X.509 encoder used for the Android TV client
 * identity: the certificate must parse back and its signature must verify.
 */
public final class DerTest {

    @Test
    public void selfSignedCertificateParsesAndVerifies() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();

        X509Certificate certificate = Der.selfSignedCertificate(
                keyPair.getPrivate(), keyPair.getPublic(), "FreeRemote");

        assertNotNull(certificate);
        assertEquals("CN=FreeRemote",
                certificate.getSubjectX500Principal().getName());
        assertEquals(certificate.getSubjectX500Principal(),
                certificate.getIssuerX500Principal());
        certificate.checkValidity();
        assertTrue(certificate.getSerialNumber().signum() > 0);

        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initVerify(keyPair.getPublic());
        signature.update(certificate.getTBSCertificate());
        assertTrue(signature.verify(certificate.getSignature()));
    }

    @Test
    public void certificateCarriesTheGeneratedPublicKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();

        X509Certificate certificate = Der.selfSignedCertificate(
                keyPair.getPrivate(), keyPair.getPublic(), "FreeRemote");

        assertEquals(keyPair.getPublic(), certificate.getPublicKey());
    }
}
