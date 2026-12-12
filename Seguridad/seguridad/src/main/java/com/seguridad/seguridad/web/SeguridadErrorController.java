package com.seguridad.seguridad.web;

import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Controller
@RequestMapping("/error")
public class SeguridadErrorController implements ErrorController {

    private final String accessUrl;

    public SeguridadErrorController(@Value("${app.acceso.base-url}") String accessUrl) {
        this.accessUrl = accessUrl;
    }

    @RequestMapping
    public Object handleError(HttpServletRequest request, HttpServletResponse response, Model model) {
        Object attribute = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int status = attribute instanceof Integer code ? code : response.getStatus();
        return render(status, request, response, model);
    }

    @RequestMapping("/{status}")
    public Object handleStatus(@PathVariable int status, HttpServletRequest request,
            HttpServletResponse response, Model model) {
        return render(status, request, response, model);
    }

    private Object render(int requestedStatus, HttpServletRequest request,
            HttpServletResponse response, Model model) {
        int status = requestedStatus >= 400 && requestedStatus <= 599 ? requestedStatus : 500;
        ErrorContent content = content(status);
        response.setStatus(status);
        if (isApiError(request)) {
            return ResponseEntity.status(status).body(Map.of(
                    "status", status, "error", content.title(), "message", content.message()));
        }
        model.addAttribute("statusCode", status);
        model.addAttribute("errorTitle", content.title());
        model.addAttribute("errorMessage", content.message());
        model.addAttribute("moduleName", "Digitrans");
        model.addAttribute("accesoUrl", accessUrl);
        return "error/general";
    }

    private static boolean isApiError(HttpServletRequest request) {
        Object errorUri = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        Object forwardUri = request.getAttribute(RequestDispatcher.FORWARD_REQUEST_URI);
        return errorUri instanceof String errorPath && errorPath.startsWith("/api/")
                || forwardUri instanceof String forwardPath && forwardPath.startsWith("/api/");
    }

    private static ErrorContent content(int status) {
        return switch (status) {
            case 400 -> new ErrorContent("Solicitud inválida", "Revisa los datos enviados e inténtalo de nuevo.");
            case 401 -> new ErrorContent("Inicia sesión para continuar", "Tu sesión puede haber expirado. Vuelve a ingresar a tu cuenta.");
            case 403 -> new ErrorContent("Acceso restringido", "No tienes permiso para consultar esta sección.");
            case 404 -> new ErrorContent("Página no encontrada", "No encontramos la página que estás buscando.");
            case 405 -> new ErrorContent("Acción no disponible", "Esta acción no está disponible para esta dirección.");
            case 429 -> new ErrorContent("Demasiados intentos", "Espera un momento antes de volver a intentarlo.");
            case 502, 503, 504 -> new ErrorContent("Servicio no disponible", "Digitrans no está disponible por el momento.");
            default -> new ErrorContent("Ocurrió un problema", "No pudimos completar la solicitud. Intenta nuevamente más tarde.");
        };
    }

    private record ErrorContent(String title, String message) { }
}
