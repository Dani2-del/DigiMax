package com.seguridad.seguridad.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClientException;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;
import org.springframework.mock.web.MockHttpServletResponse;

import com.seguridad.seguridad.service.AccessSessionsClient;
import com.seguridad.seguridad.service.AccountSecurityClient;
import com.seguridad.seguridad.service.RecentFinancialActivityClient;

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

    private static SecurityHomeController controller(AccessSessionsClient sessionsClient) {
        return new SecurityHomeController(
                sessionsClient,
                mock(AccountSecurityClient.class),
                mock(RecentFinancialActivityClient.class),
                "http://localhost:8080",
                false);
    }
}
