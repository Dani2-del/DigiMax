package com.Juegos.Juegos.service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.Juegos.Juegos.model.CompraJuego;
import com.Juegos.Juegos.model.TarjetaJuego;
import com.Juegos.Juegos.repository.CompraJuegoRepository;
import com.Juegos.Juegos.repository.TarjetaJuegoRepository;
import com.Juegos.Juegos.service.PagosClient.ResultadoPago;

@Service
public class ComprasJuegosService {
    private static final Pattern OPERACION_VALIDA = Pattern.compile("[A-Za-z0-9._:-]{8,100}");
    private static final char[] ALFABETO = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private final TarjetaJuegoRepository tarjetas;
    private final CompraJuegoRepository compras;
    private final CompraJuegoTransiciones transiciones;
    private final PagosClient pagos;
    private final SecureRandom random;
    private final Clock clock;

    public ComprasJuegosService(TarjetaJuegoRepository tarjetas, CompraJuegoRepository compras,
            CompraJuegoTransiciones transiciones, PagosClient pagos, SecureRandom random, Clock clock) {
        this.tarjetas = tarjetas;
        this.compras = compras;
        this.transiciones = transiciones;
        this.pagos = pagos;
        this.random = random;
        this.clock = clock;
    }

    public List<CompraJuego> historial(String usuarioId) { return compras.findByUsuarioIdOrderByFechaDesc(usuarioId); }
    public CompraJuego buscar(String usuarioId, String id) {
        return compras.findById(id).filter(c -> usuarioId.equals(c.getUsuarioId()))
                .orElseThrow(() -> new IllegalArgumentException("No se encontró esa compra."));
    }

    public CompraJuego comprar(String usuarioId, String correo, String productoId, String operacionId) {
        String id = validarOperacion(operacionId);
        Optional<CompraJuego> previa = compras.findById(id);
        if (previa.isPresent()) return reanudar(usuarioId, previa.get());
        TarjetaJuego tarjeta = tarjetas.findById(productoId == null ? "" : productoId)
                .filter(TarjetaJuego::isActivo)
                .orElseThrow(() -> new IllegalArgumentException("La tarjeta seleccionada ya no está disponible."));
        if (!StringUtils.hasText(correo) || correo.trim().length() > 254)
            throw new IllegalArgumentException("El correo de tu cuenta no es válido.");

        LocalDateTime ahora = LocalDateTime.now(clock);
        CompraJuego compra = new CompraJuego();
        compra.setOperacionId(id);
        compra.setUsuarioId(usuarioId);
        compra.setCorreo(correo.trim());
        compra.setTarjetaId(tarjeta.getId());
        compra.setTarjetaNombre(tarjeta.getNombre());
        compra.setTipoProducto(tarjeta.getTipoProducto());
        compra.setCategoria(tarjeta.getCategoria());
        compra.setPlataforma(tarjeta.getPlataforma());
        compra.setRegion(tarjeta.getRegion());
        compra.setPortadaUrl(tarjeta.getPortadaUrl());
        compra.setValorTarjeta(tarjeta.getValorTarjeta());
        compra.setMonedaValor(tarjeta.getMonedaValor());
        compra.setMonto(tarjeta.getPrecioCop());
        compra.setEstado(CompraJuego.PROCESSING);
        compra.setFecha(ahora);
        compra.setActualizadaEn(ahora);
        try {
            compras.insert(compra);
        } catch (DuplicateKeyException exception) {
            CompraJuego existente = compras.findById(id).filter(c -> usuarioId.equals(c.getUsuarioId()))
                    .orElseThrow(() -> exception);
            return reanudar(usuarioId, existente);
        }
        return conciliarPago(compra);
    }

    public CompraJuego refrescar(String usuarioId, String id) {
        CompraJuego compra = buscar(usuarioId, id);
        return requiereRevision(compra) ? conciliarPago(compra) : compra;
    }

    public CompraJuego conciliarPago(CompraJuego compra) {
        ResultadoPago resultado = StringUtils.hasText(compra.getIdPagoProveedor())
                ? pagos.consultar(compra.getIdPagoProveedor())
                : pagos.iniciar(compra.getOperacionId(), compra.getMonto(),
                        (compra.getTipoProducto() == null ? "Producto digital" : compra.getTipoProducto().getNombre())
                                + " " + compra.getTarjetaNombre()
                                + " · región " + compra.getRegion(),
                        compra.getCorreo());
        Optional<CompraJuego> cambio = transiciones.aplicarPago(compra.getOperacionId(), resultado.idProveedor(),
                resultado.estado(), LocalDateTime.now(clock));
        if (cambio.isPresent() && CompraJuego.PAID.equals(cambio.get().getEstado())) {
            asignarCodigo(cambio.get());
        }
        return compras.findById(compra.getOperacionId()).orElse(compra);
    }

    public void generarCodigoDemoSiFalta(CompraJuego compra) {
        if (CompraJuego.PAID.equals(compra.getEstado()) && !StringUtils.hasText(compra.getCodigoDemo())) {
            asignarCodigo(compra);
        }
    }

    private CompraJuego reanudar(String usuarioId, CompraJuego compra) {
        if (!usuarioId.equals(compra.getUsuarioId()))
            throw new IllegalArgumentException("La operación no pertenece a tu cuenta.");
        return requiereRevision(compra) ? conciliarPago(compra) : compra;
    }

    private void asignarCodigo(CompraJuego compra) {
        StringBuilder codigo = new StringBuilder("DEMO-").append(compra.getPlataforma().getCodigo()).append('-');
        for (int grupo = 0; grupo < 3; grupo++) {
            if (grupo > 0) codigo.append('-');
            for (int i = 0; i < 4; i++) codigo.append(ALFABETO[random.nextInt(ALFABETO.length)]);
        }
        transiciones.asignarCodigoDemo(compra.getOperacionId(), codigo.toString(), LocalDateTime.now(clock));
    }

    private static boolean requiereRevision(CompraJuego compra) {
        return CompraJuego.PROCESSING.equals(compra.getEstado()) || CompraJuego.PENDING.equals(compra.getEstado());
    }
    private static String validarOperacion(String value) {
        if (value == null || !OPERACION_VALIDA.matcher(value.trim()).matches())
            throw new IllegalArgumentException("Identificador de operación inválido.");
        return value.trim();
    }
}
