package com.Servicio.Billetera.web;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.Servicio.Billetera.model.AccionVerificacionTarjeta;
import com.Servicio.Billetera.model.BilleteraUniversal;
import com.Servicio.Billetera.model.DisenoTarjeta;
import com.Servicio.Billetera.model.EstadoTarjeta;
import com.Servicio.Billetera.model.MovimientoBilletera;
import com.Servicio.Billetera.security.AuthenticatedIdentity;
import com.Servicio.Billetera.service.BilleteraService;
import com.Servicio.Billetera.service.LectorClient;
import com.Servicio.Billetera.service.MailDeliveryException;
import com.Servicio.Billetera.service.ReciboPdfGenerator;
import com.Servicio.Billetera.service.SaldoInsuficienteException;
import com.Servicio.Billetera.service.VerificacionTarjetaService;
import com.Servicio.Billetera.service.VerificacionTarjetaService.ErrorVerificacionTarjeta;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Controller
@Validated
public class BilleteraController {

    private final BilleteraService billeteraService;
    private final VerificacionTarjetaService verificacionService;
    private final String accesoUrl;
    private final LectorClient lectorClient;

    public BilleteraController(
            BilleteraService billeteraService,
            VerificacionTarjetaService verificacionService,
            @Value("${app.acceso.base-url}") String accesoUrl,
            LectorClient lectorClient) {
        this.billeteraService = billeteraService;
        this.verificacionService = verificacionService;
        this.accesoUrl = accesoUrl;
        this.lectorClient = lectorClient;
    }

    @GetMapping("/")
    public String index(@AuthenticationPrincipal AuthenticatedIdentity identity, Model model) {
        Optional<BilleteraUniversal> wallet = billeteraService.buscar(identity.id());
        model.addAttribute("identity", identity);
        model.addAttribute("wallet", wallet.orElse(null));
        model.addAttribute("walletExists", wallet.isPresent());
        BilleteraUniversal currentWallet = wallet.orElse(null);
        LocalDateTime nextKeyChangeAt = currentWallet == null
                || currentWallet.getLlaveDigitransUltimoCambioEn() == null
                ? null : currentWallet.getLlaveDigitransUltimoCambioEn().plusHours(24);
        model.addAttribute("llaveCambioDisponible",
                billeteraService.puedeCambiarLlaveDigitrans(currentWallet));
        model.addAttribute("llaveCambioDisponibleEn", nextKeyChangeAt);
        LectorClient.Profile rfidProfile = null;
        boolean lectorDisponible = false;
        String lectorEstado = null;
        if (wallet.isPresent()) {
            try {
                rfidProfile = lectorClient.profile(identity.id());
                lectorDisponible = true;
            } catch (RestClientResponseException exception) {
                lectorDisponible = exception.getStatusCode().value() == 404;
                if (!lectorDisponible) {
                    lectorEstado = "Lector respondió HTTP " + exception.getStatusCode().value()
                            + ". Verifica que ambos servicios tengan la misma LECTOR_API_KEY.";
                }
            } catch (ResourceAccessException | IllegalStateException exception) {
                lectorEstado = exception instanceof IllegalStateException
                        ? exception.getMessage()
                        : "No se pudo conectar con Lector. Revisa LECTOR_BASE_URL y que el puerto 8086 esté activo.";
            }
        }
        model.addAttribute("rfidProfile", rfidProfile);
        model.addAttribute("lectorDisponible", lectorDisponible);
        model.addAttribute("lectorEstado", lectorEstado);
        AccionVerificacionTarjeta pendingAction =
                verificacionService.accionPendiente(identity.id()).orElse(null);
        model.addAttribute("verificacionPendiente", pendingAction);
        model.addAttribute("creacionPendiente", pendingAction == AccionVerificacionTarjeta.CREAR);
        model.addAttribute("congelacionPendiente", pendingAction == AccionVerificacionTarjeta.CONGELAR);
        model.addAttribute("descongelacionPendiente", pendingAction == AccionVerificacionTarjeta.DESCONGELAR);
        model.addAttribute("disenos", DisenoTarjeta.values());
        model.addAttribute("puedeAdministrar",
                SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                        .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority())
                                || "MODERATOR_BILLETERA".equals(authority.getAuthority())));
        model.addAttribute("movimientos", wallet.map(BilleteraUniversal::getMovimientos)
                .map(movimientos -> movimientos.stream()
                        .sorted(Comparator.comparing(MovimientoBilletera::getFecha,
                                Comparator.nullsLast(Comparator.reverseOrder())))
                        .toList())
                .orElse(List.of()));
        model.addAttribute("cargaOperationId", UUID.randomUUID().toString());
        model.addAttribute("accesoUrl", accesoUrl);
        model.addAttribute("adminUrl", "/admin/dashboard");
        return "billetera";
    }

    @PostMapping("/llave/guardar")
    public String saveDigitransKey(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestParam String llave,
            RedirectAttributes redirectAttributes) {
        try {
            BilleteraService.ReservaLlaveDigitrans reserva =
                    billeteraService.reservarLlaveDigitrans(identity.id(), llave);
            redirectAttributes.addFlashAttribute("mensaje", reserva.cambio()
                    ? "Reservamos tu nueva llave. La anterior seguirá funcionando mientras se activa."
                    : "Reservamos tu Llave Digitrans. Estará lista para recibir dinero en cinco minutos.");
        } catch (BilleteraService.LlaveDigitransOcupadaException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
            redirectAttributes.addFlashAttribute("llaveSugerencias", exception.getSugerencias());
            redirectAttributes.addFlashAttribute("llaveIngresada", llave);
        } catch (IllegalArgumentException | IllegalStateException
                | BilleteraService.WalletNotFoundException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
            redirectAttributes.addFlashAttribute("llaveIngresada", llave);
        }
        return "redirect:/#llave-digitrans";
    }

    @PostMapping("/rfid/registrar")
    public String registerRfid(@AuthenticationPrincipal AuthenticatedIdentity identity,
            RedirectAttributes redirectAttributes) {
        try {
            BilleteraUniversal wallet = billeteraService.obtener(identity.id());
            if (wallet.getEstado() != EstadoTarjeta.ACTIVA) {
                throw new IllegalStateException("Activa tu tarjeta Digitrans antes de registrar una RFID.");
            }
            LectorClient.Profile profile = lectorClient.claim(identity.id());
            redirectAttributes.addFlashAttribute("mensaje", "Tarjeta RFID " + profile.uid()
                    + " vinculada a tu perfil.");
        } catch (RestClientResponseException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getStatusCode().value() == 409
                    ? "No hay tarjetas RFID disponibles. Consulta al administrador del proyecto."
                    : "Lector respondió con un error (HTTP " + exception.getStatusCode().value() + ").");
        } catch (ResourceAccessException | IllegalStateException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage() == null
                    ? "No se pudo conectar con Lector." : exception.getMessage());
        } catch (BilleteraService.WalletNotFoundException exception) {
            redirectAttributes.addFlashAttribute("error", "Activa primero tu tarjeta Digitrans.");
        }
        return "redirect:/";
    }

    @PostMapping("/rfid/desvincular")
    public String unlinkRfid(@AuthenticationPrincipal AuthenticatedIdentity identity,
            RedirectAttributes redirectAttributes) {
        try {
            lectorClient.unlink(identity.id());
            redirectAttributes.addFlashAttribute("mensaje",
                    "Tarjeta RFID desvinculada. Quedó disponible para otro usuario.");
        } catch (RestClientResponseException exception) {
            redirectAttributes.addFlashAttribute("error", "No se pudo desvincular la tarjeta RFID.");
        } catch (ResourceAccessException | IllegalStateException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage() == null
                    ? "No se pudo conectar con Lector." : exception.getMessage());
        }
        return "redirect:/";
    }

    @PostMapping("/tarjeta/crear")
    public String createWallet(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            RedirectAttributes redirectAttributes) {
        try {
            verificacionService.iniciar(
                    identity.id(), identity.email(), identity.name(), AccionVerificacionTarjeta.CREAR);
            redirectAttributes.addFlashAttribute("mensaje",
                    "Te enviamos un código de 6 dígitos para verificar y activar tu tarjeta.");
        } catch (IllegalArgumentException | MailDeliveryException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/";
    }

    @PostMapping("/tarjeta/congelar")
    public String freezeWallet(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            RedirectAttributes redirectAttributes) {
        try {
            billeteraService.obtener(identity.id());
            verificacionService.iniciar(
                    identity.id(), identity.email(), identity.name(), AccionVerificacionTarjeta.CONGELAR);
            redirectAttributes.addFlashAttribute("mensaje",
                    "Te enviamos un código de 6 dígitos para confirmar la congelación de tu tarjeta.");
        } catch (IllegalArgumentException | MailDeliveryException
                | BilleteraService.WalletNotFoundException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/";
    }

    @PostMapping("/tarjeta/descongelar")
    public String unfreezeWallet(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            RedirectAttributes redirectAttributes) {
        try {
            billeteraService.obtener(identity.id());
            verificacionService.iniciar(
                    identity.id(), identity.email(), identity.name(), AccionVerificacionTarjeta.DESCONGELAR);
            redirectAttributes.addFlashAttribute("mensaje",
                    "Te enviamos un código de 6 dígitos para confirmar la activación de tu tarjeta.");
        } catch (IllegalArgumentException | MailDeliveryException
                | BilleteraService.WalletNotFoundException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/";
    }

    @PostMapping("/tarjeta/desactivar")
    public String deactivateWallet(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            RedirectAttributes redirectAttributes) {
        try {
            verificacionService.iniciar(
                    identity.id(), identity.email(), identity.name(), AccionVerificacionTarjeta.DESACTIVAR);
            redirectAttributes.addFlashAttribute("mensaje",
                    "Te enviamos un código de 6 dígitos para confirmar la desactivación de tu tarjeta.");
        } catch (IllegalArgumentException | MailDeliveryException | BilleteraService.WalletNotFoundException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/";
    }

    @PostMapping("/tarjeta/verificar")
    public String verifyCardAction(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestParam String codigo,
            RedirectAttributes redirectAttributes) {
        try {
            AccionVerificacionTarjeta accion = verificacionService.verificar(identity.id(), codigo);
            switch (accion) {
                case CREAR -> {
                    billeteraService.crear(identity.id());
                    redirectAttributes.addFlashAttribute("mensaje",
                            "Tu tarjeta Digitrans fue verificada y está lista para usarse.");
                }
                case DESACTIVAR -> {
                    billeteraService.desactivar(identity.id());
                    redirectAttributes.addFlashAttribute("mensaje",
                            "La tarjeta fue desactivada. Su saldo e historial se conservaron para tu próxima tarjeta.");
                }
                case CONGELAR -> {
                    billeteraService.congelar(identity.id());
                    redirectAttributes.addFlashAttribute("mensaje",
                            "Tu tarjeta está congelada. No se pueden realizar transacciones mientras permanezca así.");
                }
                case DESCONGELAR -> {
                    billeteraService.descongelar(identity.id());
                    redirectAttributes.addFlashAttribute("mensaje", "Tu tarjeta Digitrans está activa nuevamente.");
                }
            }
        } catch (ErrorVerificacionTarjeta | BilleteraService.WalletNotFoundException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/";
    }

    @PostMapping("/tarjeta/verificacion/reenviar")
    public String resendCardVerification(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            RedirectAttributes redirectAttributes) {
        try {
            AccionVerificacionTarjeta accion = verificacionService.accionPendiente(identity.id())
                    .orElseThrow(() -> new ErrorVerificacionTarjeta(
                            VerificacionTarjetaService.EstadoErrorVerificacion.REQUERIDA));
            verificacionService.iniciar(identity.id(), identity.email(), identity.name(), accion);
            redirectAttributes.addFlashAttribute("mensaje", "Te enviamos un nuevo código de verificación.");
        } catch (ErrorVerificacionTarjeta | IllegalArgumentException | MailDeliveryException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/";
    }

    @PostMapping("/tarjeta/diseno")
    public String changeCardDesign(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestParam DisenoTarjeta diseno,
            RedirectAttributes redirectAttributes) {
        try {
            billeteraService.cambiarDiseno(identity.id(), diseno);
            redirectAttributes.addFlashAttribute("mensaje", "Se actualizó el diseño de tu tarjeta.");
        } catch (IllegalArgumentException | BilleteraService.WalletNotFoundException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/";
    }

    @PostMapping("/saldo/abonar")
    public String addSimulatedBalance(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestParam @NotNull @DecimalMin("1.00") @DecimalMax("1000000.00") BigDecimal monto,
            @RequestParam String metodoPago,
            @RequestParam @NotBlank @Size(max = 100) String operationId,
            RedirectAttributes redirectAttributes) {
        try {
            billeteraService.iniciarCargaSimulada(
                    identity.id(), identity.email(), monto, operationId, metodoPago);
            return "redirect:/transacciones/" + operationId + "?cargando=true";
        } catch (IllegalArgumentException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        } catch (BilleteraService.WalletNotFoundException exception) {
            redirectAttributes.addFlashAttribute("error",
                    "Activa tu tarjeta Digitrans antes de cargar saldo.");
        } catch (BilleteraService.WalletFrozenException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        } catch (ResourceAccessException exception) {
            redirectAttributes.addFlashAttribute("error",
                    "Pagos no está disponible. La solicitud quedó guardada; vuelve a revisar la carga desde los movimientos.");
        } catch (RestClientResponseException exception) {
            redirectAttributes.addFlashAttribute("error", "Pagos respondió con un error (HTTP "
                    + exception.getStatusCode().value()
                    + "). Si la solicitud quedó pendiente, revísala desde los movimientos.");
        }
        return "redirect:/";
    }

    @PostMapping("/saldo/{operationId}/revisar")
    public String reviewSimulatedBalance(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @PathVariable String operationId,
            RedirectAttributes redirectAttributes) {
        try {
            billeteraService.revisarCarga(identity.id(), operationId, identity.email());
            return "redirect:/transacciones/" + operationId;
        } catch (IllegalArgumentException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        } catch (BilleteraService.WalletNotFoundException exception) {
            redirectAttributes.addFlashAttribute("error",
                    "Activa tu tarjeta Digitrans antes de revisar la carga.");
        } catch (BilleteraService.WalletFrozenException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        } catch (ResourceAccessException exception) {
            redirectAttributes.addFlashAttribute("error",
                    "No se pudo consultar Pagos. La carga conserva su estado actual; inténtalo más tarde.");
        } catch (RestClientResponseException exception) {
            redirectAttributes.addFlashAttribute("error", "Pagos respondió con un error (HTTP "
                    + exception.getStatusCode().value() + ").");
        }
        return "redirect:/";
    }

    @GetMapping("/transacciones/{operationId}")
    public String transactionResult(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @PathVariable String operationId,
            @RequestParam(defaultValue = "false") boolean cargando,
            @RequestAttribute("_csrf") CsrfToken csrfToken,
            Model model) {
        MovimientoBilletera movement = buscarMovimiento(identity.id(), operationId);
        boolean successful = transaccionExitosa(movement);
        boolean pending = esTransaccionPendiente(movement);
        boolean showLoading = pending || cargando;
        csrfToken.getToken();
        model.addAttribute("identity", identity);
        model.addAttribute("movimiento", movement);
        model.addAttribute("exitosa", successful);
        model.addAttribute("cargando", showLoading);
        model.addAttribute("csrfToken", csrfToken.getToken());
        model.addAttribute("revisarUrl", "/saldo/" + operationId + "/revisar");
        model.addAttribute("mensajeResultado", successful
                ? "Transacción exitosa. El movimiento quedó registrado en tu Billetera."
                : mensajeEstadoMovimiento(movement));
        model.addAttribute("reciboUrl", "/transacciones/" + operationId + "/recibo.pdf");
        return "resultado-transaccion";
    }

    @GetMapping("/transacciones/{operationId}/recibo.pdf")
    public ResponseEntity<byte[]> downloadReceipt(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @PathVariable String operationId) {
        MovimientoBilletera movement = buscarMovimiento(identity.id(), operationId);
        String estado = estadoMovimiento(movement);
        List<String> lines = List.of(
                "DIGITRANS | BILLETERA",
                "RECIBO DE TRANSACCION",
                "Estado: " + estado,
                "Operacion: " + movement.getOperacionId(),
                "Fecha: " + fechaMovimiento(movement),
                "Cliente: " + safeText(identity.name(), "No disponible"),
                "Servicio: " + safeText(movement.getServicio(), "Billetera"),
                "Detalle: " + safeText(movement.getDescripcion(), "Movimiento registrado"),
                "Valor: COP " + movimientoMonto(movement),
                "Metodo de pago: " + (movement.getMetodoPago() == null ? "No aplica" : movement.getMetodoPago()),
                "Referencia de pago: " + (movement.getIdPagoProveedor() == null
                        ? "No aplica" : movement.getIdPagoProveedor()),
                "Comprobante de una operacion registrada en DigiTrans. Las cargas de saldo usan pago simulado.");
        byte[] pdf = ReciboPdfGenerator.generar(lines);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=recibo-billetera-" + safeFilename(operationId) + ".pdf")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(pdf);
    }

    private MovimientoBilletera buscarMovimiento(String usuarioId, String operationId) {
        return billeteraService.historial(usuarioId).stream()
                .filter(item -> operationId.equals(item.getOperacionId()))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static boolean transaccionExitosa(MovimientoBilletera movement) {
        String type = movement.getTipo() == null ? "" : movement.getTipo();
        String paymentState = movement.getEstadoPago() == null ? "" : movement.getEstadoPago();
        return !type.endsWith("PENDIENTE") && !type.endsWith("RECHAZADO")
                && !"PENDIENTE".equals(paymentState)
                && !"RECHAZADO".equals(paymentState)
                && !"CANCELADO".equals(paymentState);
    }

    private static boolean esTransaccionPendiente(MovimientoBilletera movement) {
        return "ABONO_PENDIENTE".equals(movement.getTipo())
                || "PENDIENTE".equals(movement.getEstadoPago())
                || "INICIANDO".equals(movement.getEstadoPago());
    }

    private static String estadoMovimiento(MovimientoBilletera movement) {
        String type = movement.getTipo() == null ? "" : movement.getTipo();
        if (type.endsWith("PENDIENTE")) {
            return "PENDIENTE";
        }
        if (type.endsWith("RECHAZADO")) {
            return "RECHAZADO";
        }
        return "APROBADO".equals(movement.getEstadoPago()) || movement.getEstadoPago() == null
                ? "EXITOSA" : movement.getEstadoPago();
    }

    private static String mensajeEstadoMovimiento(MovimientoBilletera movement) {
        return switch (estadoMovimiento(movement)) {
            case "PENDIENTE" -> "La transacción todavía está pendiente de confirmación.";
            case "RECHAZADO", "RECHAZADA" -> "La transacción fue rechazada y no se completó.";
            case "CANCELADO", "CANCELADA" -> "La transacción fue cancelada.";
            default -> "El movimiento quedó registrado.";
        };
    }

    private static String fechaMovimiento(MovimientoBilletera movement) {
        return movement.getFecha() == null ? "No disponible"
                : movement.getFecha().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss"));
    }

    private static String movimientoMonto(MovimientoBilletera movement) {
        return movement.getMonto() == null ? "0.00"
                : movement.getMonto().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private static String safeFilename(String value) {
        return value.replaceAll("[^A-Za-z0-9_-]", "_");
    }

    private static String safeText(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    @RestController
    @RequestMapping("/api/wallet/me")
    public static class BilleteraApiController {

        private final BilleteraService billeteraService;
        private final VerificacionTarjetaService verificacionService;

        public BilleteraApiController(
                BilleteraService billeteraService, VerificacionTarjetaService verificacionService) {
            this.billeteraService = billeteraService;
            this.verificacionService = verificacionService;
        }

        @GetMapping
        public ResponseEntity<?> wallet(@AuthenticationPrincipal AuthenticatedIdentity identity) {
            return billeteraService.buscar(identity.id())
                    .<ResponseEntity<?>>map(wallet -> ResponseEntity.ok(WalletResponse.from(wallet)))
                    .orElseGet(() -> ResponseEntity.notFound().build());
        }

        @PostMapping
        public ResponseEntity<?> createWallet(@AuthenticationPrincipal AuthenticatedIdentity identity) {
            try {
                verificacionService.iniciar(
                        identity.id(), identity.email(), identity.name(), AccionVerificacionTarjeta.CREAR);
                return ResponseEntity.accepted().body(new ApiMessage("Se envió un código de verificación."));
            } catch (IllegalArgumentException | MailDeliveryException exception) {
                return ResponseEntity.badRequest().body(new ApiError(exception.getMessage()));
            }
        }

        @PostMapping("/freeze")
        public ResponseEntity<?> freeze(
                @AuthenticationPrincipal AuthenticatedIdentity identity) {
            try {
                billeteraService.obtener(identity.id());
                verificacionService.iniciar(
                        identity.id(), identity.email(), identity.name(), AccionVerificacionTarjeta.CONGELAR);
                return ResponseEntity.accepted().body(new ApiMessage("Se envió un código de verificación."));
            } catch (IllegalArgumentException | MailDeliveryException exception) {
                return ResponseEntity.badRequest().body(new ApiError(exception.getMessage()));
            } catch (BilleteraService.WalletNotFoundException exception) {
                return ResponseEntity.notFound().build();
            }
        }

        @PostMapping("/unfreeze")
        public ResponseEntity<?> unfreeze(
                @AuthenticationPrincipal AuthenticatedIdentity identity) {
            try {
                billeteraService.obtener(identity.id());
                verificacionService.iniciar(
                        identity.id(), identity.email(), identity.name(), AccionVerificacionTarjeta.DESCONGELAR);
                return ResponseEntity.accepted().body(new ApiMessage("Se envió un código de verificación."));
            } catch (IllegalArgumentException | MailDeliveryException exception) {
                return ResponseEntity.badRequest().body(new ApiError(exception.getMessage()));
            } catch (BilleteraService.WalletNotFoundException exception) {
                return ResponseEntity.notFound().build();
            }
        }

        @PostMapping("/deactivate")
        public ResponseEntity<?> deactivate(
                @AuthenticationPrincipal AuthenticatedIdentity identity) {
            try {
                billeteraService.obtener(identity.id());
                verificacionService.iniciar(
                        identity.id(), identity.email(), identity.name(), AccionVerificacionTarjeta.DESACTIVAR);
                return ResponseEntity.accepted().body(new ApiMessage("Se envió un código de verificación."));
            } catch (IllegalArgumentException | MailDeliveryException exception) {
                return ResponseEntity.badRequest().body(new ApiError(exception.getMessage()));
            } catch (BilleteraService.WalletNotFoundException exception) {
                return ResponseEntity.notFound().build();
            }
        }

        @PostMapping("/verification")
        public ResponseEntity<?> verifyCardAction(
                @AuthenticationPrincipal AuthenticatedIdentity identity,
                @Valid @RequestBody CardVerificationRequest request) {
            try {
                AccionVerificacionTarjeta accion = verificacionService.verificar(identity.id(), request.code());
                return switch (accion) {
                    case CREAR -> ResponseEntity.ok(
                            WalletResponse.from(billeteraService.crear(identity.id())));
                    case DESACTIVAR -> {
                        billeteraService.desactivar(identity.id());
                        yield ResponseEntity.noContent().build();
                    }
                    case CONGELAR -> ResponseEntity.ok(
                            WalletResponse.from(billeteraService.congelar(identity.id())));
                    case DESCONGELAR -> ResponseEntity.ok(
                            WalletResponse.from(billeteraService.descongelar(identity.id())));
                };
            } catch (ErrorVerificacionTarjeta exception) {
                return ResponseEntity.badRequest().body(new ApiError(exception.getMessage()));
            } catch (BilleteraService.WalletNotFoundException exception) {
                return ResponseEntity.notFound().build();
            }
        }

        @PostMapping("/design")
        public ResponseEntity<?> changeDesign(
                @AuthenticationPrincipal AuthenticatedIdentity identity,
                @Valid @RequestBody DesignRequest request) {
            try {
                return ResponseEntity.ok(
                        WalletResponse.from(billeteraService.cambiarDiseno(identity.id(), request.design())));
            } catch (IllegalArgumentException exception) {
                return ResponseEntity.badRequest().body(new ApiError(exception.getMessage()));
            } catch (BilleteraService.WalletNotFoundException exception) {
                return ResponseEntity.notFound().build();
            }
        }

        @GetMapping("/movements")
        public ResponseEntity<?> movements(@AuthenticationPrincipal AuthenticatedIdentity identity) {
            return billeteraService.buscar(identity.id())
                    .<ResponseEntity<?>>map(wallet -> ResponseEntity.ok(wallet.getMovimientos().stream()
                            .map(MovementResponse::from)
                            .toList()))
                    .orElseGet(() -> ResponseEntity.notFound().build());
        }

        @PostMapping("/debits")
        public ResponseEntity<?> debit(
                @AuthenticationPrincipal AuthenticatedIdentity identity,
                @Valid @RequestBody DebitRequest request) {
            try {
                BilleteraUniversal wallet = billeteraService.debitar(
                        identity.id(), request.amount(), request.operationId(), request.description());
                return ResponseEntity.ok(WalletResponse.from(wallet));
            } catch (SaldoInsuficienteException exception) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(new ApiError(exception.getMessage()));
            } catch (BilleteraService.WalletNotFoundException exception) {
                return ResponseEntity.notFound().build();
            } catch (BilleteraService.WalletFrozenException exception) {
                return ResponseEntity.status(HttpStatus.LOCKED)
                        .body(new ApiError(exception.getMessage()));
            } catch (IllegalArgumentException exception) {
                return ResponseEntity.badRequest().body(new ApiError(exception.getMessage()));
            }
        }
    }

    public record DebitRequest(
            @NotBlank @Size(max = 100) String operationId,
            @NotNull @DecimalMin("0.01") @DecimalMax("1000000.00") BigDecimal amount,
            @NotBlank @Size(max = 160) String description) {
    }

    public record DesignRequest(@NotNull DisenoTarjeta design) {
    }

    public record CardVerificationRequest(
            @NotBlank @Size(min = 6, max = 6) @Pattern(regexp = "\\d{6}") String code) {
    }

    public record ApiMessage(String message) {
    }

    public record WalletResponse(
            String userId, String cardNumber, BigDecimal balance, EstadoTarjeta status, DisenoTarjeta design) {
        private static WalletResponse from(BilleteraUniversal wallet) {
            return new WalletResponse(wallet.getUsuarioId(), wallet.getNumeroTarjeta(), wallet.getSaldo(),
                    wallet.getEstado(), wallet.getDiseno());
        }
    }

    public record MovementResponse(
            String operationId,
            String type,
            String description,
            BigDecimal amount,
            java.time.LocalDateTime date,
            String paymentId,
            String paymentStatus,
            String paymentMethod) {
        private static MovementResponse from(MovimientoBilletera movement) {
            return new MovementResponse(movement.getOperacionId(), movement.getTipo(),
                    movement.getDescripcion(), movement.getMonto(), movement.getFecha(),
                    movement.getIdPagoProveedor(), movement.getEstadoPago(), movement.getMetodoPago());
        }
    }

    public record ApiError(String message) {
    }
}
