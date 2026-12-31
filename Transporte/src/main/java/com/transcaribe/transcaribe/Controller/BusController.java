package com.transcaribe.transcaribe.Controller;

import com.transcaribe.transcaribe.Model.Usuario;
import com.transcaribe.transcaribe.Model.Tarjeta;
import com.transcaribe.transcaribe.Model.SistemaTransporte;
import com.transcaribe.transcaribe.Model.RutaTransmilenio;
import com.transcaribe.transcaribe.Model.RutaTransmetro;
import com.transcaribe.transcaribe.Repository.BusRepository;
import com.transcaribe.transcaribe.Repository.UsuarioRepository;
import com.transcaribe.transcaribe.service.BusService;
import com.transcaribe.transcaribe.service.CatalogoRutasTransmilenioService;
import com.transcaribe.transcaribe.service.CatalogoRutasTransmetroService;
import com.transcaribe.transcaribe.service.PlataformaService;
import com.transcaribe.transcaribe.service.EmailService;
import com.transcaribe.transcaribe.service.LectorClient;
import com.transcaribe.transcaribe.service.PagosClient;
import com.transcaribe.transcaribe.service.TransaccionService;
import com.transcaribe.transcaribe.Util.TarifaTranscaribe;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import jakarta.servlet.http.HttpSession;
import java.util.UUID;
import java.util.Locale;

@Controller
@RequestMapping("/api/buses")
public class BusController {

    private static final Logger LOGGER = LoggerFactory.getLogger(BusController.class);

    @Autowired
    private BusService busService;

    @Autowired
    private PlataformaService service;

    @Autowired
    private BusRepository busRepository;

    @Autowired
    private UsuarioRepository usuarioRepository;

    @Autowired
    private CatalogoRutasTransmilenioService catalogoRutasTransmilenioService;

    @Autowired
    private CatalogoRutasTransmetroService catalogoRutasTransmetroService;

    @Autowired
    private EmailService emailService;

    @Autowired
    private LectorClient lectorClient;

    @Autowired
    private PagosClient pagosClient;

    @Autowired
    private TransaccionService transaccionService;

    private static final String PASAJE_SESSION_PREFIX = "pasajePasarela:";

    @PostMapping("/pagar/{usuarioId}/{busId}")
    @ResponseBody
    public ResponseEntity<String> pagar(
            @PathVariable String usuarioId, 
            @PathVariable String busId,
            @RequestParam String numeroTarjeta,
            @RequestParam(required = false) String operationId,
            HttpSession session) {
        try {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || !authentication.isAuthenticated()) {
                return ResponseEntity.status(401).body("Inicia sesión para pagar el pasaje.");
            }
            Usuario cuentaAutenticada = usuarioRepository.findByCorreo(authentication.getName())
                    .orElse(null);
            if (cuentaAutenticada == null || !usuarioId.equals(cuentaAutenticada.getId())) {
                return ResponseEntity.status(403).body("Solo puedes pagar viajes desde tu propia cuenta.");
            }
            SistemaTransporte sistema = obtenerSistemaActual(session);
            if (sistema == null) {
                return ResponseEntity.badRequest().body("Selecciona un sistema de transporte válido.");
            }
            if (sistema != SistemaTransporte.TRANSCARIBE) {
                return ResponseEntity.status(403)
                        .body("Las operaciones de buses están disponibles por ahora solo para Transcaribe.");
            }
            String resultado = busService.pagarPasajeConTarjetaEspecifica(
                    usuarioId, busId, numeroTarjeta, sistema,
                    operationId == null || operationId.isBlank() ? UUID.randomUUID().toString() : operationId);
            if (resultado.contains("está congelada")) {
                return ResponseEntity.status(423).body(resultado);
            }
            if (resultado.contains("Saldo insuficiente") || resultado.contains("no es válida")) {
                return ResponseEntity.badRequest().body(resultado);
            }
            try {
                Usuario usuarioDestino = service.buscarPorId(usuarioId);
                if (usuarioDestino != null) {
                    double costoPasaje = (double) TarifaTranscaribe.paraSistema(sistema);
                    String saldoRestante = resultado.split("\\$")[1]; 
                    emailService.enviarNotificacionGasto(
                        usuarioDestino.getCorreo(),
                        usuarioDestino.getNombre(),
                        costoPasaje,
                        saldoRestante
                    );

                    Tarjeta tarjetaUsada = usuarioDestino.getTarjetas().stream()
                        .filter(t -> t.getNumeroTarjeta().equals(numeroTarjeta)
                                && t.getSistemaTransporte() == sistema)
                        .findFirst()
                        .orElse(null);
                    if (tarjetaUsada != null) {
                        service.verificarYNotificarLimiteSaldo(usuarioDestino, tarjetaUsada);
                    }
                }
            } catch (Exception e) {
                System.err.println("Error al enviar el correo de ticket: " + e.getMessage());
            }         
            return ResponseEntity.ok(resultado);
            
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Error al procesar el pago: " + e.getMessage());
        }
    }

    @PostMapping("/setup")
    @ResponseBody
    public ResponseEntity<String> setup(HttpSession session) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getAuthorities().stream()
                .noneMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()))) {
            return ResponseEntity.status(403).body("Se requiere el rol de administrador.");
        }
        if (obtenerSistemaActual(session) != SistemaTransporte.TRANSCARIBE) {
            return ResponseEntity.status(403)
                    .body("La configuración de buses está disponible solo para Transcaribe.");
        }
        busService.crearBusDePrueba();
        return ResponseEntity.ok("Bus de prueba creado exitosamente con sus rutas originales");
    }
    @PostMapping("/simular-viaje")
    public String simularViaje(@RequestParam String usuarioId,
                               @RequestParam(required = false) String numeroTarjeta,
                               @RequestParam(defaultValue = "NORMAL") String modoPago,
                               @RequestParam(required = false) String uidRfid,
                               @RequestParam(required = false) String operationId,
                               RedirectAttributes redirectAttributes,
                               HttpSession session) {
        
        try {
            SistemaTransporte sistema = obtenerSistemaActual(session);
            if (sistema == null) {
                return "redirect:/menu";
            }
            if (sistema != SistemaTransporte.TRANSCARIBE
                    && sistema != SistemaTransporte.TRANSMILENIO
                    && sistema != SistemaTransporte.TRANSMETRO) {
                redirectAttributes.addFlashAttribute("error",
                        "Las operaciones de buses están disponibles por ahora solo para Transcaribe.");
                return "redirect:/menu";
            }
            usuarioId = usuarioRepository.findByCorreo(
                    SecurityContextHolder.getContext().getAuthentication().getName())
                    .orElseThrow(() -> new RuntimeException("Usuario no encontrado")).getId();
            String safeOperationId = operationId == null || operationId.isBlank()
                    ? UUID.randomUUID().toString()
                    : operationId;
            if ("RFID".equalsIgnoreCase(modoPago)) {
                if (uidRfid == null || uidRfid.isBlank()) {
                    redirectAttributes.addFlashAttribute("error", "Presenta una tarjeta RFID para simular el viaje.");
                    return "redirect:/menu";
                }
                double fare = TarifaTranscaribe.paraSistema(sistema);
                var ride = lectorClient.charge(uidRfid, usuarioId, safeOperationId, sistema.name(),
                        java.math.BigDecimal.valueOf(fare));
                var usuario = usuarioRepository.findById(usuarioId)
                        .orElseThrow(() -> new RuntimeException("Usuario de Transporte no encontrado."));
                transaccionService.registrarViajeRfid(usuario, ride.charged().doubleValue(), ride.cardNumber(),
                        safeOperationId, sistema);
                String montoTexto = String.format(Locale.forLanguageTag("es-CO"), "%,.0f", fare);
                String detalle = "Saldo disponible en Billetera: $" + ride.balance();
                return iniciarPasarelaPasaje(
                        usuario, sistema, BigDecimal.valueOf(fare), montoTexto, detalle,
                        "Tarjeta Digitrans (RFID)", "TARJETA_CREDITO_DEBITO", safeOperationId,
                        session, redirectAttributes);
            }
            if (numeroTarjeta == null || numeroTarjeta.isBlank()) {
                redirectAttributes.addFlashAttribute("error", "Selecciona una tarjeta para pagar el viaje.");
                return "redirect:/menu";
            }
            String resultado;
            if (sistema == SistemaTransporte.TRANSMILENIO) {
                RutaTransmilenio ruta = catalogoRutasTransmilenioService.obtenerRutaAleatoria().orElse(null);
                if (ruta == null) {
                    redirectAttributes.addFlashAttribute("error", "No hay rutas activas de TransMilenio configuradas.");
                    return "redirect:/menu";
                }
                resultado = busService.simularViajeTransmilenio(
                        usuarioId, numeroTarjeta, ruta, safeOperationId);
            } else if (sistema == SistemaTransporte.TRANSMETRO) {
                RutaTransmetro ruta = catalogoRutasTransmetroService.obtenerRutaAleatoriaActiva()
                        .orElse(null);
                if (ruta == null) {
                    redirectAttributes.addFlashAttribute("error", "No hay rutas activas de Transmetro configuradas.");
                    return "redirect:/menu";
                }
                resultado = busService.simularViajeTransmetro(
                        usuarioId, numeroTarjeta, ruta, safeOperationId);
            } else {
                var buses = busRepository.findAll().stream()
                        .filter(bus -> bus.getSistemaTransporte() == SistemaTransporte.TRANSCARIBE)
                        .toList();
                if (buses.isEmpty()) {
                    redirectAttributes.addFlashAttribute("error", "No hay buses configurados. Ejecuta el setup primero.");
                    return "redirect:/menu";
                }
                String busId = buses.get(0).getId();
                resultado = busService.pagarPasajeConTarjetaEspecifica(
                        usuarioId, busId, numeroTarjeta, sistema, safeOperationId);
            }

            if (esSaldoInsuficiente(resultado)) {
                return "redirect:/saldo-insuficiente";
            }
            if (resultado.contains("Cobro exitoso")) {
                long tarifa = TarifaTranscaribe.paraSistema(sistema);
                String montoTexto = String.format(Locale.forLanguageTag("es-CO"), "%,d", tarifa);
                Usuario u = null;
                try {
                    u = service.buscarPorId(usuarioId);
                    if (u != null) {
                        String saldoRestante = resultado.split("\\$")[1];
                        emailService.enviarNotificacionGasto(
                            u.getCorreo(),
                            u.getNombre(),
                            (double) tarifa,
                            saldoRestante
                        );

                        Tarjeta tarjetaUsada = u.getTarjetas().stream()
                            .filter(t -> t.getNumeroTarjeta().equals(numeroTarjeta)
                                    && t.getSistemaTransporte() == sistema)
                            .findFirst()
                            .orElse(null);
                        if (tarjetaUsada != null) {
                            service.verificarYNotificarLimiteSaldo(u, tarjetaUsada);
                        }
                    }
                } catch (Exception ex) {
                    System.err.println("Error correo simulación: " + ex.getMessage());
                }
                return iniciarPasarelaPasaje(
                        u, sistema, BigDecimal.valueOf(tarifa), montoTexto, resultado,
                        "Tarjeta " + sistema.getNombre(), "TARJETA_CREDITO_DEBITO", safeOperationId,
                        session, redirectAttributes);
            } else if (resultado.startsWith("Pago ya procesado")) {
                redirectAttributes.addFlashAttribute("pagoSistema", sistema.name());
                redirectAttributes.addFlashAttribute("pagoDetalle", resultado);
                return "redirect:/pago-exitoso";
            } else {
                redirectAttributes.addFlashAttribute("error", resultado + " ❌");
            }

        } catch (RestClientResponseException e) {
            String responseBody = e.getResponseBodyAsString();
            if (esSaldoInsuficiente(responseBody) || esSaldoInsuficiente(e.getMessage())) {
                return "redirect:/saldo-insuficiente";
            }
            if (responseBody.contains("no está vinculada a una cuenta")
                    || responseBody.contains("pertenece a otra cuenta")) {
                redirectAttributes.addFlashAttribute("error", "La tarjeta no está asociada a tu cuenta.");
            } else {
                LOGGER.error("Falló una dependencia al simular el viaje. Sistema={}, estadoHTTP={}",
                        obtenerSistemaActual(session), e.getStatusCode().value(), e);
                redirectAttributes.addFlashAttribute("error",
                        "No se pudo completar la simulación del viaje. Revisa el log de Transporte.");
            }
        } catch (Exception e) {
            if (esSaldoInsuficiente(e.getMessage())) {
                return "redirect:/saldo-insuficiente";
            }
            LOGGER.error("Error inesperado al simular el viaje. Sistema={}",
                    obtenerSistemaActual(session), e);
            redirectAttributes.addFlashAttribute("error",
                    "No se pudo completar la simulación del viaje. Revisa el log de Transporte.");
        }

        return "redirect:/menu";
    }

    @GetMapping("/pasaje/procesando")
    public String procesandoPasaje(@RequestParam String operationId,
                                   org.springframework.ui.Model model,
                                   HttpSession session) {
        Object raw = session.getAttribute(PASAJE_SESSION_PREFIX + operationId);
        if (!(raw instanceof PasajePasarelaState state)) {
            return "redirect:/menu";
        }
        SistemaTransporte sistema = SistemaTransporte.valueOf(state.sistema());
        model.addAttribute("pasaje", state);
        model.addAttribute("operationId", operationId);
        model.addAttribute("sistemaActual", sistema);
        return "usuarios/cuenta/pasaje-procesando";
    }

    @GetMapping("/pasaje/estado")
    @ResponseBody
    public ResponseEntity<Map<String, String>> estadoPasaje(@RequestParam String operationId,
                                                            HttpSession session) {
        Object raw = session.getAttribute(PASAJE_SESSION_PREFIX + operationId);
        if (!(raw instanceof PasajePasarelaState state)) {
            return ResponseEntity.notFound().build();
        }
        String estadoActual = state.estado();
        if (!"APROBADO".equals(estadoActual)
                && !"RECHAZADO".equals(estadoActual)
                && !"CANCELADO".equals(estadoActual)
                && state.idProveedor() != null && !state.idProveedor().isBlank()) {
            try {
                PagosClient.Resultado consulta = pagosClient.consultar(state.idProveedor());
                estadoActual = consulta.estado().toUpperCase(Locale.ROOT);
                session.setAttribute(PASAJE_SESSION_PREFIX + operationId, state.withEstado(estadoActual));
            } catch (Exception ex) {
                LOGGER.warn("No se pudo consultar estado de pasaje en Pagos operationId={}", operationId, ex);
            }
        }
        return ResponseEntity.ok(Map.of(
                "estado", estadoActual,
                "idProveedor", state.idProveedor() == null ? "" : state.idProveedor()
        ));
    }

    @GetMapping("/pasaje/completar")
    public String completarPasaje(@RequestParam String operationId,
                                  RedirectAttributes redirectAttributes,
                                  HttpSession session) {
        Object raw = session.getAttribute(PASAJE_SESSION_PREFIX + operationId);
        if (!(raw instanceof PasajePasarelaState state)) {
            return "redirect:/menu";
        }
        session.removeAttribute(PASAJE_SESSION_PREFIX + operationId);
        redirectAttributes.addFlashAttribute("pagoSistema", state.sistema());
        redirectAttributes.addFlashAttribute("pagoMonto", state.montoTexto());
        redirectAttributes.addFlashAttribute("pagoDetalle", state.detalle());
        redirectAttributes.addFlashAttribute("pagoProveedorId", state.idProveedor());
        return "redirect:/pago-exitoso";
    }

    private String iniciarPasarelaPasaje(Usuario usuario,
                                         SistemaTransporte sistema,
                                         BigDecimal monto,
                                         String montoTexto,
                                         String detalle,
                                         String metodoVisible,
                                         String metodoPagos,
                                         String operationId,
                                         HttpSession session,
                                         RedirectAttributes redirectAttributes) {
        String pagador = usuario != null && usuario.getCorreo() != null && !usuario.getCorreo().isBlank()
                ? usuario.getCorreo()
                : SecurityContextHolder.getContext().getAuthentication().getName();
        String referencia = "TRANSPORTE-PASAJE-" + operationId;
        String idProveedor = "";
        String estado = "APROBADO";
        try {
            PagosClient.Resultado resultado = pagosClient.iniciar(
                    referencia,
                    monto,
                    "Pago de pasaje " + sistema.getNombre(),
                    pagador,
                    metodoPagos);
            idProveedor = resultado.idProveedor();
            estado = resultado.estado().toUpperCase(Locale.ROOT);
        } catch (Exception ex) {
            LOGGER.warn("No se pudo registrar el pasaje en Pagos (operationId={}): {}", operationId, ex.getMessage());
            redirectAttributes.addFlashAttribute("error",
                    "No se pudo autenticar el pago con la pasarela de pagos: " + ex.getMessage());
            return "redirect:/menu";
        }
        PasajePasarelaState state = new PasajePasarelaState(
                operationId,
                sistema.name(),
                sistema.getNombre(),
                metodoVisible,
                monto,
                montoTexto,
                detalle,
                idProveedor,
                estado,
                LocalDateTime.now());
        session.setAttribute(PASAJE_SESSION_PREFIX + operationId, state);
        return "redirect:/api/buses/pasaje/procesando?operationId=" + operationId;
    }

    public record PasajePasarelaState(
            String operationId,
            String sistema,
            String sistemaNombre,
            String metodoVisible,
            BigDecimal monto,
            String montoTexto,
            String detalle,
            String idProveedor,
            String estado,
            LocalDateTime fecha) {
        public PasajePasarelaState withEstado(String nuevoEstado) {
            return new PasajePasarelaState(operationId, sistema, sistemaNombre, metodoVisible,
                    monto, montoTexto, detalle, idProveedor, nuevoEstado, fecha);
        }
    }

    private boolean esSaldoInsuficiente(String texto) {
        return texto != null && texto.toLowerCase(Locale.ROOT).contains("saldo insuficiente");
    }

    private SistemaTransporte obtenerSistemaActual(HttpSession session) {
        Object sistema = session.getAttribute(SistemaTransporte.SESSION_ATTRIBUTE);
        return sistema instanceof SistemaTransporte seleccionado && seleccionado.estaDisponible()
                ? seleccionado
                : null;
    }
}
