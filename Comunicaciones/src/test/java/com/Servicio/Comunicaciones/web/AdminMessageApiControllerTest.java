package com.Servicio.Comunicaciones.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.Servicio.Comunicaciones.model.InboxMessage;
import com.Servicio.Comunicaciones.repository.InboxMessageRepository;
import com.Servicio.Comunicaciones.security.AuthenticatedIdentity;
import com.Servicio.Comunicaciones.web.AdminMessageApiController.BatchSendRequest;
import com.Servicio.Comunicaciones.web.AdminMessageApiController.HistoryResponse;
import com.Servicio.Comunicaciones.web.AdminMessageApiController.SendMessageRequest;

class AdminMessageApiControllerTest {

    private InboxMessageRepository repository;
    private AdminMessageApiController controller;

    @BeforeEach
    void setUp() {
        repository = mock(InboxMessageRepository.class);
        controller = new AdminMessageApiController(repository);
    }

    @Test
    void moderatorSendUsesAssignedServiceCodeAndIgnoresSpoofedServiceCode() {
        AuthenticatedIdentity moderator = new AuthenticatedIdentity(
                "mod-1", "mod@digitrans.co", "Mod Recargas", "ROLE_MODERATOR", "RECARGAS_MOVIL");
        SendMessageRequest request = new SendMessageRequest(
                "user-1", "Juan", "Aviso de recarga", "Tu recarga fue revisada.",
                null, null, "IMPORTANTE", "SERVICIO_ADMIN");

        controller.send(moderator, "Bearer token", request);

        ArgumentCaptor<InboxMessage> captor = ArgumentCaptor.forClass(InboxMessage.class);
        verify(repository).save(captor.capture());
        InboxMessage saved = captor.getValue();
        assertEquals("RECARGAS_MOVIL", saved.getServiceCode());
        assertEquals("Recargas m\u00f3viles", saved.getService());
        assertEquals("ROLE_MODERATOR", saved.getSenderRole());
        assertEquals("Mod Recargas", saved.getSenderName());
        assertEquals("IMPORTANTE", saved.getCategory());
    }

    @Test
    @SuppressWarnings("unchecked")
    void moderatorBatchSendForcesAssignedServiceCode() {
        AuthenticatedIdentity moderator = new AuthenticatedIdentity(
                "mod-1", "mod@digitrans.co", "Mod Recargas", "ROLE_MODERATOR", "RECARGAS_MOVIL");
        BatchSendRequest request = new BatchSendRequest(List.of(
                new SendMessageRequest("user-1", "Ana", "Hola", "Mensaje 1", null, null, "GENERAL", "BILLETERA"),
                new SendMessageRequest("user-2", "Luis", "Hola", "Mensaje 2", null, null, "GENERAL", null)),
                "STREAMING");

        controller.sendBatch(moderator, "Bearer token", request);

        ArgumentCaptor<List<InboxMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(repository).saveAll(captor.capture());
        List<InboxMessage> saved = captor.getValue();
        assertEquals(2, saved.size());
        assertEquals("RECARGAS_MOVIL", saved.get(0).getServiceCode());
        assertEquals("Recargas m\u00f3viles", saved.get(0).getService());
        assertEquals("RECARGAS_MOVIL", saved.get(1).getServiceCode());
        assertEquals("Recargas m\u00f3viles", saved.get(1).getService());
    }

    @Test
    void moderatorAssignedToAdminServiceCodeIsForbidden() {
        AuthenticatedIdentity moderator = new AuthenticatedIdentity(
                "mod-2", "mod2@digitrans.co", "Mod Fake", "ROLE_MODERATOR", "SERVICIO_ADMIN");
        SendMessageRequest request = new SendMessageRequest(
                "user-1", "Juan", "Aviso", "Texto", null, null, "GENERAL", null);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> controller.send(moderator, "Bearer token", request));
        assertEquals(HttpStatus.FORBIDDEN, error.getStatusCode());
    }

    @Test
    void moderatorWithoutValidServiceAssignmentIsForbidden() {
        AuthenticatedIdentity moderator = new AuthenticatedIdentity(
                "mod-2", "mod2@digitrans.co", "Mod Sin Servicio", "ROLE_MODERATOR", null);
        SendMessageRequest request = new SendMessageRequest(
                "user-1", "Juan", "Aviso", "Texto", null, null, "GENERAL", "RECARGAS_MOVIL");

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> controller.send(moderator, "Bearer token", request));
        assertEquals(HttpStatus.FORBIDDEN, error.getStatusCode());
    }

    @Test
    void regularUserIsForbidden() {
        AuthenticatedIdentity user = new AuthenticatedIdentity(
                "u-1", "u@digitrans.co", "Usuario", "ROLE_USER", null);
        SendMessageRequest request = new SendMessageRequest(
                "user-2", "Juan", "Aviso", "Texto", null, null, "GENERAL", null);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> controller.send(user, "Bearer token", request));
        assertEquals(HttpStatus.FORBIDDEN, error.getStatusCode());
    }

    @Test
    void globalAdminDefaultsToServicioAdminAndCanSpecifyService() {
        AuthenticatedIdentity admin = new AuthenticatedIdentity(
                "admin-1", "admin@digitrans.co", "Admin Global", "ROLE_ADMIN", null);

        controller.send(admin, "Bearer token", new SendMessageRequest(
                "user-1", "Juan", "Global", "Texto", null, null, "GENERAL", null));
        controller.send(admin, "Bearer token", new SendMessageRequest(
                "user-1", "Juan", "Desde Recargas", "Texto", null, null, "GENERAL", "RECARGAS_MOVIL"));

        ArgumentCaptor<InboxMessage> captor = ArgumentCaptor.forClass(InboxMessage.class);
        verify(repository, org.mockito.Mockito.times(2)).save(captor.capture());
        assertEquals("SERVICIO_ADMIN", captor.getAllValues().get(0).getServiceCode());
        assertEquals("Administraci\u00f3n global", captor.getAllValues().get(0).getService());
        assertEquals("RECARGAS_MOVIL", captor.getAllValues().get(1).getServiceCode());
        assertEquals("Recargas m\u00f3viles", captor.getAllValues().get(1).getService());
    }

    @Test
    void moderatorHistoryIsScopedToAssignedServiceCodeEvenWithQueryParam() {
        AuthenticatedIdentity moderator = new AuthenticatedIdentity(
                "mod-1", "mod@digitrans.co", "Mod Recargas", "ROLE_MODERATOR", "RECARGAS_MOVIL");
        InboxMessage message = new InboxMessage();
        message.setId("m-1");
        message.setRecipientId("u-1");
        message.setRecipientName("Ana");
        message.setServiceCode("RECARGAS_MOVIL");
        message.setService("Recargas m\u00f3viles");
        message.setSenderName("Mod Recargas");
        message.setSenderRole("ROLE_MODERATOR");
        message.setSubject("Asunto");
        message.setBody("Cuerpo");
        message.setCategory("GENERAL");
        message.setCreatedAt(Instant.now());
        when(repository.findByServiceScope(eq("RECARGAS_MOVIL"), eq("Recargas m\u00f3viles"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(message)));

        HistoryResponse response = controller.history(moderator, "Bearer token", 0, 10, "SERVICIO_ADMIN");

        assertEquals(1, response.messages().size());
        assertEquals("RECARGAS_MOVIL", response.messages().get(0).serviceCode());
        assertEquals("Recargas m\u00f3viles", response.messages().get(0).service());
        assertEquals("ROLE_MODERATOR", response.messages().get(0).senderRole());
    }

    @Test
    void adminHistoryQueriesAllWhenServiceOmittedAndFiltersByServiceCodeWhenSpecified() {
        AuthenticatedIdentity admin = new AuthenticatedIdentity(
                "admin-1", "admin@digitrans.co", "Admin", "ROLE_ADMIN", null);
        when(repository.findAllByOrderByCreatedAtDesc(any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        when(repository.findByServiceScope(eq("SERVICIO_ADMIN"), eq("Administraci\u00f3n global"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        when(repository.findByServiceScope(eq("RECARGAS_MOVIL"), eq("Recargas m\u00f3viles"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        controller.history(admin, "Bearer token", 0, 5, null);
        controller.history(admin, "Bearer token", 0, 5, "SERVICIO_ADMIN");
        controller.history(admin, "Bearer token", 0, 10, "RECARGAS_MOVIL");

        verify(repository).findAllByOrderByCreatedAtDesc(any(Pageable.class));
        verify(repository).findByServiceScope(eq("SERVICIO_ADMIN"), eq("Administraci\u00f3n global"), any(Pageable.class));
        verify(repository).findByServiceScope(eq("RECARGAS_MOVIL"), eq("Recargas m\u00f3viles"), any(Pageable.class));
    }
}
