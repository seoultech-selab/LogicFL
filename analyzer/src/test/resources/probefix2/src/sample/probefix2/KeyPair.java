package sample.probefix2;

import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;

/**
 * A class named like a JDK type used in its own code (stellar-java-stellar-sdk KeyPair): the probe of
 * gen.generateKeyPair() has type java.security.KeyPair, which must not be imported here.
 */
public class KeyPair {
    private final java.security.PrivateKey key;

    private KeyPair(java.security.PrivateKey key) {
        this.key = key;
    }

    public static KeyPair random() throws NoSuchAlgorithmException {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        return new KeyPair(gen.generateKeyPair().getPrivate());
    }

    public boolean same(KeyPair other) {
        return key.equals(other.key);
    }
}
