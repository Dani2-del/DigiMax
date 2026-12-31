package com.seguridad.seguridad.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.ui.ConcurrentModel;
import org.springframework.web.client.RestClientException;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import static org.mockito.Mockito.when;

import com.seguridad.seguridad.security.AuthenticatedIdentity;
import com.seguridad.seguridad.service.AccessSessionsClient;
import com.seguridad.seguridad.service.AccountSecurityClient;
import com.seguridad.seguridad.service.RecentFinancialActivityClient;
import com.seguridad.seguridad.service.RecentFinancialActivityClient.Result;
import com.seguridad.seguridad.service.RecentFinancialActivityClient.Transaction;

class SecurityHomeControllerTest {

    @Test
    void closingCurrentSessionRevokesItAndExpiresTheCookie() {
        AccessSessionsClient sessionsClient = mock(AccessSessionsClient.class);
        SecurityHomeController controller = controller(sessionsClient);
        MockHttpServletResponse response = new MockHttpServletResponse();

        String view = controller.closeCurrentSession("access-token", new RedirectAttributesModelMap(), response);

        assertEquals("security/signed-out", view);
        verify(sessionsClient).closeCurrent("access-token");
        assertTrue(response.getHeader(HttpHeaders.SET_COOKIE).contains("Max-Age=0"));
    }

    @Test
    void keepsTheSessionCookieWhenAccessCannotCloseCurrentSession() {
        AccessSessionsClient sessionsClient = mock(AccessSessionsClient.class);
        doThrow(new RestClientException("Access unavailable")).when(sessionsClient).closeCurrent("access-token");
        SecurityHomeController controller = controller(sessionsClient);
        RedirectAttributesModelMap redirect = new RedirectAttributesModelMap();
        MockHttpServletResponse response = new MockHttpServletResponse();

        String view = controller.closeCurrentSession("access-token", redirect, response);

        assertEquals("redirect:/", view);
        assertEquals("No se pudo cerrar esta sesión. Inténtalo nuevamente.", redirect.getFlashAttributes().get("error"));
        assertNull(response.getHeader(HttpHeaders.SET_COOKIE));
    }

    @Test
    void movementsPaginatesByTenAndFiltersByServiceAndQuery() {
        RecentFinancialActivityClient activityClient = mock(RecentFinancialActivityClient.class);
        List<Transaction> all = IntStream.range(0, 12)
                .mapToObj(i -> new Transaction(
                        i < 10 ? "BILLETERA" : "RECARGAS",
                        "op-" + i,
                        i < 10 ? "CONSUMO" : "Transaccion " + i,
                        "Detalle " + i,
                        BigDecimal.valueOf(3900),
                        "APROBADO",
                        LocalDateTime.now().minusMinutes(i),
                        "http://localhost"))
                .toList();
        when(activityClient.all("access-token")).thenReturn(new Result(all, false, false));

        AccountSecurityClient accountClient = mock(AccountSecurityClient.class);
        when(accountClient.myTransactionReports("access-token")).thenReturn(List.of());

        SecurityHomeController controller = new SecurityHomeController(
                mock(AccessSessionsClient.class), accountClient, activityClient, "http://localhost:8080", false);
        AuthenticatedIdentity id = new AuthenticatedIdentity("u-1", "u@test.co", "Usuario", "ROLE_USER", true, false, false);
        DefaultCsrfToken csrf = new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "tok");

        ConcurrentModel page0 = new ConcurrentModel();
        assertEquals("security/movements", controller.movements(id, "access-token", csrf, 0, "", "ALL", "ALL", page0));
        assertEquals(10, ((List<?>) page0.getAttribute("financialTransactions")).size());
        assertEquals(2, page0.getAttribute("totalPages"));
        assertEquals(true, page0.getAttribute("hasNext"));

        ConcurrentModel page1 = new ConcurrentModel();
        controller.movements(id, "access-token", csrf, 1, "", "ALL", "ALL", page1);
        assertEquals(2, ((List<?>) page1.getAttribute("financialTransactions")).size());
        assertEquals(true, page1.getAttribute("hasPrevious"));

        ConcurrentModel filtered = new ConcurrentModel();
        controller.movements(id, "access-token", csrf, 0, "Detalle 11", "RECARGAS", "ALL", filtered);
        assertEquals(1, ((List<?>) filtered.getAttribute("financialTransactions")).size());
    }

    @Test
    void reportTransactionEncodesValidPngProofAndRejectsInvalidFile() throws Exception {
        RecentFinancialActivityClient activityClient = mock(RecentFinancialActivityClient.class);
        when(activityClient.all("access-token")).thenReturn(new Result(
                List.of(new Transaction("BILLETERA", "op-99", "CONSUMO", "Pasaje", BigDecimal.TEN, "APROBADO", LocalDateTime.now(), "http://localhost")),
                false, false));
        AccountSecurityClient accountClient = mock(AccountSecurityClient.class);
        SecurityHomeController controller = new SecurityHomeController(
                mock(AccessSessionsClient.class), accountClient, activityClient, "http://localhost:8080", false);
        AuthenticatedIdentity id = new AuthenticatedIdentity("u-1", "u@test.co", "Usuario", "ROLE_USER", true, false, false);

        BufferedImage img = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        MockMultipartFile png = new MockMultipartFile("imagen", "prueba.png", "image/png", out.toByteArray());

        RedirectAttributesModelMap redirectOk = new RedirectAttributesModelMap();
        assertEquals("redirect:/movements", controller.reportTransaction(
                id, "access-token", "BILLETERA", "op-99", "Otro problema", "Adjunto captura", png, redirectOk));
        verify(accountClient).createTransactionReport(
                org.mockito.ArgumentMatchers.eq("access-token"),
                org.mockito.ArgumentMatchers.eq("BILLETERA"),
                org.mockito.ArgumentMatchers.eq("op-99"),
                org.mockito.ArgumentMatchers.eq("Otro problema"),
                org.mockito.ArgumentMatchers.eq("Adjunto captura"),
                org.mockito.ArgumentMatchers.startsWith("data:image/png;base64,"));

        MockMultipartFile badFile = new MockMultipartFile("imagen", "nota.txt", "text/plain", "hola".getBytes());
        RedirectAttributesModelMap redirectErr = new RedirectAttributesModelMap();
        assertEquals("redirect:/movements", controller.reportTransaction(
                id, "access-token", "BILLETERA", "op-99", "Otro problema", "", badFile, redirectErr));
        assertEquals("Solo se permiten imágenes PNG o JPG como prueba.", redirectErr.getFlashAttributes().get("error"));
    }

    private static SecurityHomeController controller(AccessSessionsClient sessionsClient) {
        return new SecurityHomeController(
                sessionsClient,
                mock(AccountSecurityClient.class),
                mock(RecentFinancialActivityClient.class),
                "http://localhost:8080",
                false);
    }
}
