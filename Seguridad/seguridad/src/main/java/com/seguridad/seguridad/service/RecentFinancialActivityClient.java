package com.seguridad.seguridad.service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Service
public class RecentFinancialActivityClient {

    private final RestClient walletClient;
    private final RestClient rechargeClient;
    private final String walletPublicUrl;
    private final String rechargePublicUrl;

    public RecentFinancialActivityClient(
            @Value("${app.billetera.internal-url}") String walletInternalUrl,
            @Value("${app.recargas.internal-url}") String rechargeInternalUrl,
            @Value("${app.billetera.base-url}") String walletPublicUrl,
            @Value("${app.recargas.base-url}") String rechargePublicUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.walletClient = RestClient.builder().baseUrl(walletInternalUrl).requestFactory(factory).build();
        this.rechargeClient = RestClient.builder().baseUrl(rechargeInternalUrl).requestFactory(factory).build();
        this.walletPublicUrl = trimTrailingSlash(walletPublicUrl);
        this.rechargePublicUrl = trimTrailingSlash(rechargePublicUrl);
    }

    public Result recent(String token) {
        Result full = all(token);
        return new Result(full.transactions().stream().limit(10).toList(),
                full.walletUnavailable(), full.rechargesUnavailable());
    }

    public Result all(String token) {
        List<Transaction> rows = new ArrayList<>();
        boolean walletUnavailable = false;
        boolean rechargesUnavailable = false;
        try {
            List<WalletMovement> movements = walletClient.get().uri("/api/wallet/me/movements")
                    .headers(headers -> headers.setBearerAuth(token))
                    .retrieve().body(new ParameterizedTypeReference<>() { });
            if (movements != null) {
                movements.stream().filter(item -> item.date() != null)
                        .sorted(Comparator.comparing(WalletMovement::date).reversed()).map(item -> new Transaction(
                        "BILLETERA", item.operationId(), item.type(), item.description(), item.amount(),
                        item.paymentStatus(), item.date(), walletPublicUrl + "/transacciones/" + item.operationId()))
                        .forEach(rows::add);
            }
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() != 404) walletUnavailable = true;
        } catch (RestClientException | IllegalStateException exception) {
            walletUnavailable = true;
        }
        try {
            List<RechargeOperation> operations = rechargeClient.get().uri("/api/security/operations")
                    .headers(headers -> headers.setBearerAuth(token))
                    .retrieve().body(new ParameterizedTypeReference<>() { });
            if (operations != null) {
                operations.stream().filter(item -> item.date() != null).map(item -> new Transaction(
                        "RECARGAS", item.operationId(), item.transactionNumber() == null
                                ? "Recarga móvil" : "Transacción " + item.transactionNumber(),
                        safe(item.packageName(), "Recarga móvil") + " · " + safe(item.operator(), "Operador")
                                + " · " + safe(item.phone(), "Número no disponible"),
                        item.amount(), item.status(), item.date(),
                        rechargePublicUrl + "/transacciones/" + item.operationId()))
                        .forEach(rows::add);
            }
        } catch (RestClientException | IllegalStateException exception) {
            rechargesUnavailable = true;
        }
        rows.sort(Comparator.comparing(Transaction::date).reversed());
        return new Result(rows, walletUnavailable, rechargesUnavailable);
    }

    private static String safe(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String trimTrailingSlash(String value) {
        if (value == null) return "";
        return value.replaceAll("/+$", "");
    }

    public record Result(List<Transaction> transactions, boolean walletUnavailable, boolean rechargesUnavailable) { }
    public record Transaction(String service, String operationId, String label, String description,
            BigDecimal amount, String status, LocalDateTime date, String detailUrl) { }
    private record WalletMovement(String operationId, String type, String description, BigDecimal amount,
            LocalDateTime date, String paymentId, String paymentStatus, String paymentMethod) { }
    private record RechargeOperation(String operationId, Long transactionNumber, String operator, String phone,
            String packageName, BigDecimal amount, String status, LocalDateTime date) { }
}
