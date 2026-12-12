package com.Servicio.Acceso.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.matches;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.UsuarioRepository;

@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    @Mock
    private UsuarioRepository usuarios;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private EmailService emailService;

    private AccountService accountService;

    @BeforeEach
    void setUp() {
        accountService = new AccountService(usuarios, passwordEncoder, emailService);
    }

    @Test
    void registrationCreatesCentralIdentityAccount() {
        when(usuarios.findByCorreoIgnoreCase("persona@example.com")).thenReturn(Optional.empty());
        when(passwordEncoder.encode(any(CharSequence.class))).thenAnswer(invocation ->
                invocation.<CharSequence>getArgument(0).toString().equals("password-segura")
                        ? "encoded-password" : "encoded-code");

        AccountService.RegistrationResult result =
                accountService.register("Persona", " Persona@Example.com ", "password-segura");

        ArgumentCaptor<Usuario> account = ArgumentCaptor.forClass(Usuario.class);
        verify(usuarios).save(account.capture());
        Usuario created = account.getValue();
        assertThat(result).isEqualTo(AccountService.RegistrationResult.CREATED);
        assertThat(created.getCorreo()).isEqualTo("persona@example.com");
        assertThat(created.getPasswordHash()).isEqualTo("encoded-password");
        assertThat(created.getRole()).isEqualTo(Usuario.ROLE_USER);
        assertThat(created.getCodigoVerificacion()).isEqualTo("encoded-code");
        assertThat(created.getCodigoVerificacionExpira()).isAfter(LocalDateTime.now());
        verify(emailService).enviarCodigoVerificacion(
                eq("persona@example.com"), eq("Persona"), matches("\\d{6}"));
    }

    @Test
    void verifiesAccountWithoutProvisioningUniversalWallet() {
        Usuario pending = new Usuario("persona@example.com", "encoded-password", "Persona");
        pending.setId("user-1");
        pending.setCodigoVerificacion("123456");
        pending.setCodigoVerificacionExpira(LocalDateTime.now().plusMinutes(5));
        when(usuarios.findByCorreoIgnoreCase("persona@example.com")).thenReturn(Optional.of(pending));
        assertThat(accountService.verifyAccount("persona@example.com", "123456"))
                .isEqualTo(AccountService.VerificationResult.VERIFIED);

        assertThat(pending.isVerificado()).isTrue();
        verify(usuarios).save(pending);
    }
}
