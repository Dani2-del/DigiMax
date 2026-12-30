package com.Servicio.RecargasMovil.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import com.Servicio.RecargasMovil.security.RemoteAccessAuthenticationFilter;
import com.Servicio.RecargasMovil.service.CommunicationsClient;
import com.Servicio.RecargasMovil.service.CommunicationsClient.SendMessageRequest;

class AdminMessagesControllerTest {

    private CommunicationsClient communicationsClient;
    private MockRestServiceServer mockServer;
    private AdminMessagesController controller;

    @BeforeEach
    void setUp() {
        communicationsClient = mock(CommunicationsClient.class);
        RestClient.Builder builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        controller = new AdminMessagesController(communicationsClient, "http://acceso.local", builder.build());
    }

    private static MockHttpServletRequest requestWithToken(String token) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE, token);
        return request;
    }

    @Test
    void individualSendSendsWithRecargasServiceCode() {
        mockServer.expect(requestTo("http://acceso.local/api/admin/users/u-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"id":"u-1","name":"Ana","email":"ana@test.co","role":"ROLE_USER","active":true}
                        """, MediaType.APPLICATION_JSON));

        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();
        String view = controller.send("INDIVIDUAL", "u-1", null, "Aviso", "Tu recarga fue procesada.",
                "IMPORTANTE", null, requestWithToken("jwt-token"), flash);

        assertEquals("redirect:/admin/mensajes", view);
        ArgumentCaptor<SendMessageRequest> captor = ArgumentCaptor.forClass(SendMessageRequest.class);
        verify(communicationsClient).send(eq("jwt-token"), captor.capture());
        assertEquals("u-1", captor.getValue().recipientId());
        assertEquals("Ana", captor.getValue().recipientName());
        assertEquals("RECARGAS_MOVIL", captor.getValue().serviceCode());
        assertEquals("IMPORTANTE", captor.getValue().category());
        assertTrue(flash.getFlashAttributes().containsKey("mensaje"));
        mockServer.verify();
    }

    @Test
    @SuppressWarnings("unchecked")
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
    void allSendBatchesActiveRechargeUsers() {
        mockServer.expect(requestTo("http://acceso.local/api/admin/users/recargas"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {
                          "content": [
                            {"id":"u-1","name":"Ana","email":"ana@test.co","role":"ROLE_USER","active":true},
                            {"id":"u-2","name":"Luis","email":"luis@test.co","role":"ROLE_USER","active":true}
                          ],
                          "totalElements": 2,
                          "totalPages": 1,
                          "page": 0,
                          "size": 100
                        }
                        """, MediaType.APPLICATION_JSON));

        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();
        String view = controller.send("ALL", null, null, "Mantenimiento", "Ventana programada.",
                "GENERAL", null, requestWithToken("jwt-token"), flash);

        assertEquals("redirect:/admin/mensajes", view);
        ArgumentCaptor<List<SendMessageRequest>> captor = ArgumentCaptor.forClass(List.class);
        verify(communicationsClient).sendBatch(eq("jwt-token"), captor.capture(), eq("RECARGAS_MOVIL"));
        assertEquals(2, captor.getValue().size());
        assertTrue(flash.getFlashAttributes().containsKey("mensaje"));
        mockServer.verify();
    }

    @Test
    void searchRecipientsReturnsMatchingActiveUsers() {
        mockServer.expect(requestTo("http://acceso.local/api/admin/users/recargas"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {
                          "content": [
                            {"id":"u-1","name":"Ana","email":"ana@test.co","role":"ROLE_USER","active":true}
                          ],
                          "totalElements": 1,
                          "totalPages": 1,
                          "page": 0,
                          "size": 10
                        }
                        """, MediaType.APPLICATION_JSON));

        var response = controller.searchRecipients("an", requestWithToken("jwt-token"));
        assertEquals(200, response.getStatusCode().value());
        assertEquals(1, response.getBody().size());
        assertEquals("Ana", response.getBody().get(0).name());
        mockServer.verify();
    }
}
