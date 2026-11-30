package dev.finedata.sources.internal;

import dev.finedata.connectors.Connector.ConnectionConfig;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class SecretCipher {
    private final SecretKeySpec encryption;
    private final SecretKeySpec signing;
    private final SecureRandom random = new SecureRandom();

    SecretCipher(@Value("${finedata.encryption-key}") String base64) throws GeneralSecurityException {
        byte[] key = Base64.getDecoder().decode(base64.trim());
        if (key.length != 32) {
            throw new IllegalArgumentException("FineData encryption key must be 32 bytes in Base64");
        }
        encryption = new SecretKeySpec(key, "AES");
        var derive = Mac.getInstance("HmacSHA256");
        derive.init(new SecretKeySpec(key, "HmacSHA256"));
        signing = new SecretKeySpec(derive.doFinal("FineData diagnostic v1".getBytes(StandardCharsets.UTF_8)), "HmacSHA256");
        Arrays.fill(key, (byte) 0);
    }

    byte[] encrypt(UUID id, String password) {
        var nonce = new byte[12];
        random.nextBytes(nonce);
        try {
            var encrypted = cipher(Cipher.ENCRYPT_MODE, id, nonce).doFinal(password.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array();
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Cannot encrypt source secret");
        }
    }

    String decrypt(UUID id, byte[] ciphertext) {
        try {
            var nonce = Arrays.copyOfRange(ciphertext, 0, 12);
            return new String(cipher(Cipher.DECRYPT_MODE, id, nonce).doFinal(ciphertext, 12, ciphertext.length - 12),
                    StandardCharsets.UTF_8);
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Cannot decrypt source secret");
        }
    }

    private Cipher cipher(int mode, UUID id, byte[] nonce) throws GeneralSecurityException {
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, encryption, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(id.toString().getBytes(StandardCharsets.US_ASCII));
        return cipher;
    }

    byte[] fingerprint(ConnectionConfig config) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(signing);
            for (String value : List.of(config.engine(), config.host(), Integer.toString(config.port()), config.database(),
                    config.username(), config.password(), Boolean.toString(config.tlsEnabled()),
                    Boolean.toString(config.trustServerCertificate()), Integer.toString(config.timeoutSeconds()))) {
                var bytes = value.getBytes(StandardCharsets.UTF_8);
                mac.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
                mac.update(bytes);
            }
            return mac.doFinal();
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Cannot authenticate diagnostic configuration");
        }
    }
}
