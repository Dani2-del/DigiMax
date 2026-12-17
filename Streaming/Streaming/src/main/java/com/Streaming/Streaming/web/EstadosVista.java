package com.Streaming.Streaming.web;

import java.util.Map;

import com.Streaming.Streaming.model.CompraStreaming;

/** Etiquetas legibles y clases de color para mostrar los estados en las pantallas. */
final class EstadosVista {

    static final Map<String, String> ETIQUETAS_COMPRA = Map.of(
            CompraStreaming.STATUS_PROCESSING, "Procesando pago",
            CompraStreaming.STATUS_PAYMENT_PENDING, "Pago pendiente",
            CompraStreaming.STATUS_PAID, "Pagada · lista para activar",
            CompraStreaming.STATUS_ACTIVATED, "Activada",
            CompraStreaming.STATUS_REJECTED, "Pago rechazado");

    static final Map<String, String> CLASES_COMPRA = Map.of(
            CompraStreaming.STATUS_PROCESSING, "pendiente",
            CompraStreaming.STATUS_PAYMENT_PENDING, "pendiente",
            CompraStreaming.STATUS_PAID, "lista",
            CompraStreaming.STATUS_ACTIVATED, "activa",
            CompraStreaming.STATUS_REJECTED, "rechazada");

    static final Map<String, String> ETIQUETAS_CORREO = Map.of(
            CompraStreaming.MAIL_PENDING, "Enviando el código…",
            CompraStreaming.MAIL_SENT, "Código enviado a tu correo",
            CompraStreaming.MAIL_FAILED, "No pudimos enviar el correo; reintentando");

    private EstadosVista() {
    }
}
