package dev.finedata.ingestion.internal;

import static dev.finedata.ingestion.internal.Ingestion.*;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
final class Protection {
    private final SecretKeySpec key;

    Protection(@Value("${finedata-ingestion-hmac:}") String secret) {
        var bytes = Base64.getDecoder().decode(secret.strip());
        if (bytes.length != 32) {
            throw new IllegalStateException("La clé HMAC d’ingestion doit contenir 32 octets.");
        }
        key = new SecretKeySpec(bytes, "HmacSHA256");
    }

    Mac session() {
        try {
            var mac = Mac.getInstance(key.getAlgorithm());
            mac.init(key);
            return mac;
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("HMAC indisponible.");
        }
    }

    static Object apply(Policy policy, Object value, Mac mac) {
        if (value == null) return null;
        return switch (policy) {
            case NONE -> value;
            case FULL_MASK -> "****";
            case PARTIAL_MASK -> partial((String) value);
            case HASH -> HexFormat.of().formatHex(mac.doFinal(ExportSchema.text(value).getBytes(StandardCharsets.UTF_8)));
            case NULLIFY, EXCLUDE -> null;
        };
    }

    private static String partial(String value) {
        return value.codePointCount(0, value.length()) < 4 ? "****"
                : value.substring(0, value.offsetByCodePoints(0, 1)) + "****"
                + value.substring(value.offsetByCodePoints(value.length(), -1));
    }
}
