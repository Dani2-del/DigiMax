package com.Servicio.Acceso.service;

import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Locale;

import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.UsuarioRepository;
import com.Servicio.Acceso.security.AuthenticatedUserPrincipal;

@Service
public class CustomUserDetailsService implements UserDetailsService {

    private final UsuarioRepository usuarios;

    public CustomUserDetailsService(UsuarioRepository usuarios) {
        this.usuarios = usuarios;
    }

    @Override
    public UserDetails loadUserByUsername(String correo) throws UsernameNotFoundException {
        String normalizedEmail = correo.trim().toLowerCase(Locale.ROOT);
        Usuario usuario = usuarios.findByCorreo(normalizedEmail)
                .orElseGet(() -> usuarios.findByCorreoIgnoreCase(normalizedEmail)
                        .orElseThrow(() -> new UsernameNotFoundException("No se encontró la cuenta.")));
        String role = StringUtils.hasText(usuario.getRole()) ? usuario.getRole() : Usuario.ROLE_USER;
        if (!role.startsWith("ROLE_")) {
            role = "ROLE_" + role;
        }

        return new AuthenticatedUserPrincipal(
                usuario.getId(), usuario.getCorreo(), usuario.getNombre(), usuario.getPasswordHash(),
                role, usuario.getTelefono(), usuario.getServicioAsignado(), usuario.getFechaRegistro(),
                usuario.isActivo(), usuario.isVerificado(), usuario.isGoogleLinked(), usuario.isMfaEnabled(),
                usuario.getMfaRecoveryCodeHashes().size());
    }
}
