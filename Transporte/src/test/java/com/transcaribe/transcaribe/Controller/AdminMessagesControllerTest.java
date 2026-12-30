package com.transcaribe.transcaribe.Controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import com.transcaribe.transcaribe.Model.SistemaTransporte;
import com.transcaribe.transcaribe.Model.Usuario;
import com.transcaribe.transcaribe.Repository.UsuarioRepository;
import com.transcaribe.transcaribe.service.AccessIdentityClient;
import com.transcaribe.transcaribe.service.AccessUser;
import com.transcaribe.transcaribe.service.CommunicationsClient;
import com.transcaribe.transcaribe.service.CommunicationsClient.SendMessageRequest;

class AdminMessagesControllerTest {

    private CommunicationsClient communicationsClient;
    private UsuarioRepository usuarioRepository;
    private AdminMessagesController controller;

    @BeforeEach
    void setUp() {
        communicationsClient = mock(CommunicationsClient.class);
        usuarioRepository = mock(UsuarioRepository.class);
        controller = new AdminMessagesController(communicationsClient, usuarioRepository, "http://acceso.local");
    }

    private static Usuario user(String id, String name, String email, String role, SistemaTransporte sitm) {
        Usuario u = new Usuario();
        u.setId(id);
        u.setNombre(name);
        u.setCorreo(email);
        u.setRole(role);
        u.setActivo(true);
        u.setSitm(sitm);
        return u;
    }

    private static Authentication adminAuth() {
        return new UsernamePasswordAuthenticationToken(
                "admin@test.co", "", List.of(new SimpleGrantedAuthority(Usuario.ROLE_ADMIN)));
    }

    private static Authentication moderatorAuth() {
        return new UsernamePasswordAuthenticationToken(
                "mod@test.co", "", List.of(new SimpleGrantedAuthority(Usuario.ROLE_MODERATOR)));
    }

    @Test
    void transcaribeAdminSendsOnlyToTranscaribeUser() {
        Usuario tcUser = user("u-tc", "Ana", "ana@tc.co", Usuario.ROLE_USER, SistemaTransporte.TRANSCARIBE);
        when(usuarioRepository.streamBySistemaTransporte(SistemaTransporte.TRANSCARIBE))
                .thenAnswer(inv -> Stream.of(tcUser));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(AccessIdentityClient.TOKEN_ATTRIBUTE, "jwt-token");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SistemaTransporte.SESSION_ATTRIBUTE, SistemaTransporte.TRANSCARIBE);
        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();

        String view = controller.send("INDIVIDUAL", "u-tc", null, "Aviso", "Mensaje Transcaribe",
                "IMPORTANTE", null, adminAuth(), request, session, flash);

        assertEquals("redirect:/admin/mensajes", view);
        ArgumentCaptor<SendMessageRequest> captor = ArgumentCaptor.forClass(SendMessageRequest.class);
        verify(communicationsClient).send(eq("jwt-token"), captor.capture());
        assertEquals("TRANSCARIBE", captor.getValue().serviceCode());
        assertEquals("u-tc", captor.getValue().recipientId());
        assertTrue(flash.getFlashAttributes().containsKey("mensaje"));
    }

    @Test
    void transmilenioModeratorIsScopedToTransmilenioEvenIfSessionHasTranscaribe() {
        Usuario tmUser = user("u-tm", "Luis", "luis@tm.co", Usuario.ROLE_USER, SistemaTransporte.TRANSMILENIO);
        when(usuarioRepository.streamBySistemaTransporte(SistemaTransporte.TRANSMILENIO))
                .thenAnswer(inv -> Stream.of(tmUser));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(AccessIdentityClient.TOKEN_ATTRIBUTE, "jwt-token");
        request.setAttribute(AccessIdentityClient.USER_ATTRIBUTE, new AccessUser(
                "mod-1", "Mod TM", "mod@tm.co", Usuario.ROLE_MODERATOR, true, true, null, null, "TRANSMILENIO"));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SistemaTransporte.SESSION_ATTRIBUTE, SistemaTransporte.TRANSCARIBE);

        var searchResponse = controller.searchRecipients("lu", moderatorAuth(), request, session);
        assertEquals(200, searchResponse.getStatusCode().value());
        assertEquals(1, searchResponse.getBody().size());
        assertEquals("u-tm", searchResponse.getBody().get(0).id());

        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();
        controller.send("INDIVIDUAL", "u-tm", null, "Aviso", "Solo TM",
                "GENERAL", null, moderatorAuth(), request, session, flash);

        ArgumentCaptor<SendMessageRequest> captor = ArgumentCaptor.forClass(SendMessageRequest.class);
        verify(communicationsClient).send(eq("jwt-token"), captor.capture());
        assertEquals("TRANSMILENIO", captor.getValue().serviceCode());
    }

    @Test
    void rejectsRecipientFromAnotherSystem() {
        when(usuarioRepository.streamBySistemaTransporte(SistemaTransporte.TRANSMETRO))
                .thenAnswer(inv -> Stream.empty());

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(AccessIdentityClient.TOKEN_ATTRIBUTE, "jwt-token");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SistemaTransporte.SESSION_ATTRIBUTE, SistemaTransporte.TRANSMETRO);
        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();

        String view = controller.send("INDIVIDUAL", "u-tc", null, "Aviso", "Texto",
                "GENERAL", null, adminAuth(), request, session, flash);

        assertEquals("redirect:/admin/mensajes", view);
        assertTrue(flash.getFlashAttributes().containsKey("error"));
        verifyNoInteractions(communicationsClient);
    }

    @Test
    @SuppressWarnings("unchecked")
    void allSendBatchesOnlySelectedSystemUsers() {
        Usuario u1 = user("u-1", "Uno", "uno@tm.co", Usuario.ROLE_USER, SistemaTransporte.TRANSMETRO);
        Usuario u2 = user("u-2", "Dos", "dos@tm.co", Usuario.ROLE_CONDUCTOR, SistemaTransporte.TRANSMETRO);
        when(usuarioRepository.streamBySistemaTransporte(SistemaTransporte.TRANSMETRO))
                .thenAnswer(inv -> Stream.of(u1, u2));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(AccessIdentityClient.TOKEN_ATTRIBUTE, "jwt-token");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SistemaTransporte.SESSION_ATTRIBUTE, SistemaTransporte.TRANSMETRO);
        RedirectAttributesModelMap flash = new RedirectAttributesModelMap();

        controller.send("ALL", null, null, "Operación", "Mensaje Transmetro",
                "GENERAL", null, adminAuth(), request, session, flash);

        ArgumentCaptor<List<SendMessageRequest>> captor = ArgumentCaptor.forClass(List.class);
        verify(communicationsClient).sendBatch(eq("jwt-token"), captor.capture(), eq("TRANSMETRO"));
        assertEquals(2, captor.getValue().size());
        assertEquals("TRANSMETRO", captor.getValue().get(0).serviceCode());
        assertTrue(flash.getFlashAttributes().containsKey("mensaje"));
    }
}
