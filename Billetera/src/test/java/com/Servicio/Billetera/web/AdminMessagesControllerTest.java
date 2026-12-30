package com.Servicio.Billetera.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import com.Servicio.Billetera.security.RemoteAccessAuthenticationFilter;
import com.Servicio.Billetera.service.BilleteraService;
import com.Servicio.Billetera.service.CommunicationsClient;
import com.Servicio.Billetera.service.CommunicationsClient.SendMessageRequest;
import com.Servicio.Billetera.service.WalletUserDirectoryClient;
import com.Servicio.Billetera.service.WalletUserDirectoryClient.UserPage;
import com.Servicio.Billetera.service.WalletUserDirectoryClient.UserSummary;

class AdminMessagesControllerTest {

    private CommunicationsClient communicationsClient;
    private BilleteraService billeteraService;
    private WalletUserDirectoryClient userDirectory;
    private AdminMessagesController controller;

    @BeforeEach
    void setUp() {
        communicationsClient = mock(CommunicationsClient.class);
        billeteraService = mock(BilleteraService.class);
        userDirectory = mock(WalletUserDirectoryClient.class);
        controller = new AdminMessagesController(
                communicationsClient, billeteraService, userDirectory, "http://acceso.local");
    }

    private static MockHttpServletRequest requestWithToken(String token) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE, token);
        return request;
    }

    @Test
    void individualSendSendsWithBilleteraServiceCode() {
        when(billeteraService.idsCuentasAdministrativas(null, null)).thenReturn(List.of("u-1"));
        when(userDirectory.findById("u-1", "jwt-token"))
                .thenReturn(new UserSummary("u-1", "Ana", "ana@test.co", "ROLE_USER", null, true));

        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();
        String view = controller.send("INDIVIDUAL", "u-1", null, "Aviso", "Tu movimiento fue aplicado.",
                "IMPORTANTE", null, requestWithToken("jwt-token"), flash);

        assertEquals("redirect:/admin/mensajes", view);
        ArgumentCaptor<SendMessageRequest> captor = ArgumentCaptor.forClass(SendMessageRequest.class);
        verify(communicationsClient).send(eq("jwt-token"), captor.capture());
        assertEquals("u-1", captor.getValue().recipientId());
        assertEquals("Ana", captor.getValue().recipientName());
        assertEquals("BILLETERA", captor.getValue().serviceCode());
        assertEquals("IMPORTANTE", captor.getValue().category());
        assertTrue(flash.getFlashAttributes().containsKey("mensaje"));
    }

    @Test
    void groupSendRequiresAtLeastTwoRecipients() {
        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();
        String view = controller.send("GROUP", null, List.of("u-1"), "Aviso", "Mensaje",
                "GENERAL", null, requestWithToken("jwt-token"), flash);

        assertEquals("redirect:/admin/mensajes", view);
        assertTrue(flash.getFlashAttributes().containsKey("error"));
        verifyNoInteractions(communicationsClient);
    }

    @Test
    @SuppressWarnings("unchecked")
    void allSendBatchesActiveWalletUsers() {
        when(billeteraService.idsCuentasAdministrativas(null, null)).thenReturn(List.of("u-1", "u-2"));
        when(userDirectory.findByIds(List.of("u-1", "u-2"), "jwt-token")).thenReturn(List.of(
                new UserSummary("u-1", "Ana", "ana@test.co", "ROLE_USER", null, true),
                new UserSummary("u-2", "Luis", "luis@test.co", "ROLE_USER", null, true)));

        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();
        String view = controller.send("ALL", null, null, "Mantenimiento", "Ventana programada.",
                "GENERAL", null, requestWithToken("jwt-token"), flash);

        assertEquals("redirect:/admin/mensajes", view);
        ArgumentCaptor<List<SendMessageRequest>> captor = ArgumentCaptor.forClass(List.class);
        verify(communicationsClient).sendBatch(eq("jwt-token"), captor.capture(), eq("BILLETERA"));
        assertEquals(2, captor.getValue().size());
        assertTrue(flash.getFlashAttributes().containsKey("mensaje"));
    }

    @Test
    void searchRecipientsFiltersToActiveWalletUsers() {
        when(billeteraService.idsCuentasAdministrativas(null, null)).thenReturn(List.of("u-1"));
        when(userDirectory.search("an", 0, "jwt-token")).thenReturn(new UserPage(List.of(
                new UserSummary("u-1", "Ana", "ana@test.co", "ROLE_USER", null, true),
                new UserSummary("u-2", "Andres", "andres@test.co", "ROLE_USER", null, true)),
                2, 1, 0, 100));

        var response = controller.searchRecipients("an", requestWithToken("jwt-token"));
        assertEquals(200, response.getStatusCode().value());
        assertEquals(1, response.getBody().size());
        assertEquals("Ana", response.getBody().get(0).name());
    }
}
