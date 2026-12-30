package com.Servicio.Comunicaciones.web;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public final class ServiceCatalog {

    public static final String ADMIN_SERVICE_CODE = "SERVICIO_ADMIN";
    public static final String GLOBAL_ADMIN_LABEL = "Administraci\u00f3n global";

    private static final Map<String, String> MODERATOR_LABELS = Map.of(
            "TRANSCARIBE", "Transcaribe",
            "TRANSMILENIO", "TransMilenio",
            "TRANSMETRO", "Transmetro",
            "RECARGAS_MOVIL", "Recargas m\u00f3viles",
            "BILLETERA", "Billetera universal",
            "STREAMING", "Servicios de streaming"
    );

    private ServiceCatalog() {
    }

    public static Optional<ServiceInfo> resolveModeratorService(String serviceCode) {
        if (serviceCode == null || serviceCode.isBlank()) {
            return Optional.empty();
        }
        String code = serviceCode.trim().toUpperCase(Locale.ROOT);
        String label = MODERATOR_LABELS.get(code);
        return label == null ? Optional.empty() : Optional.of(new ServiceInfo(code, label));
    }

    public static Optional<ServiceInfo> resolveAdminService(String serviceCode) {
        if (serviceCode == null || serviceCode.isBlank()) {
            return Optional.of(new ServiceInfo(ADMIN_SERVICE_CODE, GLOBAL_ADMIN_LABEL));
        }
        String code = serviceCode.trim().toUpperCase(Locale.ROOT);
        if (ADMIN_SERVICE_CODE.equals(code)) {
            return Optional.of(new ServiceInfo(ADMIN_SERVICE_CODE, GLOBAL_ADMIN_LABEL));
        }
        return resolveModeratorService(code);
    }

    public static Optional<String> displayName(String serviceCode) {
        return resolveAdminService(serviceCode)
                .filter(info -> serviceCode != null && !serviceCode.isBlank())
                .map(ServiceInfo::label);
    }

    public record ServiceInfo(String code, String label) { }
}
