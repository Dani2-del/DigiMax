package com.Servicio.Orquestador.service;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Provides one JWT signing pair to every child service started by this Orquestador. */
@Component
public class JwtRuntimeEnvironment {
    private static final Logger log = LoggerFactory.getLogger(JwtRuntimeEnvironment.class);
    private final String privateKey;
    private final String publicKey;

    public JwtRuntimeEnvironment() {
        String configuredPrivateKey = System.getenv("APP_JWT_PRIVATE_KEY");
        String configuredPublicKey = System.getenv("APP_JWT_PUBLIC_KEY");
        if (hasText(configuredPrivateKey) && hasText(configuredPublicKey)) {
            privateKey = configuredPrivateKey;
            publicKey = configuredPublicKey;
            return;
        }
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            privateKey = pem("PRIVATE KEY", pair.getPrivate().getEncoded());
            publicKey = pem("PUBLIC KEY", pair.getPublic().getEncoded());
            log.warn("Orquestador no recibió el par APP_JWT_* del entorno; generó un par RSA compartido para los módulos que inicie.");
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo preparar el par RSA compartido para los módulos", e);
        }
    }

    public boolean keysReady() {
        return hasText(privateKey) && hasText(publicKey);
    }

    public void applyTo(Map<String, String> environment) {
        environment.put("APP_JWT_PRIVATE_KEY", privateKey);
        environment.put("APP_JWT_PUBLIC_KEY", publicKey);
    }

    private static String pem(String label, byte[] bytes) {
        String encoded = Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(bytes);
        return "-----BEGIN " + label + "-----\n" + encoded + "\n-----END " + label + "-----";
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
