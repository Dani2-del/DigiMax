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
import com.transcaribe.transcaribe.service.TransaccionService;
import com.transcaribe.transcaribe.Util.TarifaTranscaribe;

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
    private TransaccionService transaccionService;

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
                redirectAttributes.addFlashAttribute("pagoSistema", sistema.name());
                redirectAttributes.addFlashAttribute("pagoMonto",
                        String.format(java.util.Locale.forLanguageTag("es-CO"), "%,.0f", fare));
                redirectAttributes.addFlashAttribute("pagoDetalle",
                        "Saldo disponible en Billetera: $" + ride.balance());
                return "redirect:/pago-exitoso";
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
                redirectAttributes.addFlashAttribute("pagoSistema", sistema.name());
                redirectAttributes.addFlashAttribute("pagoMonto",
                        String.format(java.util.Locale.forLanguageTag("es-CO"), "%,d",
                                TarifaTranscaribe.paraSistema(sistema)));
                redirectAttributes.addFlashAttribute("pagoDetalle", resultado);
                try {
                    Usuario u = service.buscarPorId(usuarioId);
                    if (u != null) {
                        String saldoRestante = resultado.split("\\$")[1];
                        emailService.enviarNotificacionGasto(
                            u.getCorreo(), 
                            u.getNombre(), 
                            (double) TarifaTranscaribe.paraSistema(sistema),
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
                return "redirect:/pago-exitoso";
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
