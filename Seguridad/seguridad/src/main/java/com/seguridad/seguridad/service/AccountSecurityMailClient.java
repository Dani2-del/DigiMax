package com.seguridad.seguridad.service;

import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
public class AccountSecurityMailClient {

    private final RestClient client;
    private final String apiKey;

    public AccountSecurityMailClient(
            @Value("${app.mail.url}") String mailUrl,
            @Value("${app.mail.api-key}") String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("MAIL_SERVICE_API_KEY debe tener un valor.");
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.client = RestClient.builder().baseUrl(mailUrl).requestFactory(factory).build();
        this.apiKey = apiKey;
    }

    public void sendPasswordChangeCode(String email, String name, String code) {
        send(email, "Confirma el cambio de contraseña de tu cuenta",
                "Hola " + safeName(name) + ",\n\nTu código para cambiar la contraseña es: " + code
                        + "\n\nVence en 10 minutos. Si no solicitaste el cambio, ignora este mensaje.");
    }

    public void sendCurrentEmailChangeCode(String currentEmail, String name, String newEmail, String code) {
        send(currentEmail, "Confirma el cambio de correo de tu cuenta",
                "Hola " + safeName(name) + ",\n\nUsa este código para autorizar el cambio de tu correo actual "
                        + "al nuevo correo solicitado: " + newEmail + ". Código: " + code
                        + "\n\nVence en 10 minutos. Si no solicitaste el cambio, ignora este mensaje.");
    }

    public void sendNewEmailVerificationCode(String newEmail, String name, String code) {
        send(newEmail, "Verifica tu nuevo correo de Digitrans",
                "Hola " + safeName(name) + ",\n\nUsa este código para demostrar que tienes acceso a este correo "
                        + "y completar el cambio solicitado. Código: " + code
                        + "\n\nVence en 10 minutos. Si no solicitaste el cambio, ignora este mensaje.");
    }

    private void send(String email, String subject, String text) {
        client.post().uri("/api/emails")
                .header("X-Mail-Service-Key", apiKey)
                .body(new MailRequest(List.of(email), subject, text, null))
                .retrieve().toBodilessEntity();
    }

    private static String safeName(String name) {
        return name == null || name.isBlank() ? "usuario" : name;
    }

    private record MailRequest(List<String> to, String subject, String text, String html) { }
}
