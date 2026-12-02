package com.odontosystem.OdontoSystem.security;

import com.odontosystem.OdontoSystem.entity.RolUsuario;
import com.odontosystem.OdontoSystem.entity.Usuario;
import com.odontosystem.OdontoSystem.repository.UsuarioRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** El filtro lee el token una sola vez y solo autentica cuentas activas; nunca deja escapar una excepción (500). */
class JwtAuthenticationFilterTest {

    private static final String CORREO = "lucia@correo.pe";

    private JwtService jwt;
    private UsuarioRepository usuarios;
    private JwtAuthenticationFilter filtro;
    private MockFilterChain cadena;

    @BeforeEach
    void setUp() {
        jwt = mock(JwtService.class);
        usuarios = mock(UsuarioRepository.class);
        filtro = new JwtAuthenticationFilter(jwt, usuarios);
        cadena = new MockFilterChain();
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void limpiar() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Token vigente de una cuenta activa: autentica leyendo el token UNA sola vez")
    void autenticaLeyendoUnaVez() throws Exception {
        tokenDe(CORREO);
        when(usuarios.findByCorreo(CORREO)).thenReturn(Optional.of(usuario(true)));

        filtro.doFilter(conToken(), new MockHttpServletResponse(), cadena);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(((UsuarioPrincipal) auth.getPrincipal()).getUsername()).isEqualTo(CORREO);
        verify(jwt, times(1)).leerClaims("abc.def.ghi");
        // Volver a leerlo era la carrera: si vencía entre las dos lecturas salía un 500
        verify(jwt, never()).isTokenValid(anyString(), any());
        verify(jwt, never()).extractCorreo(anyString());
        assertThat(cadena.getRequest()).isNotNull();
    }

    @Test
    @DisplayName("Token vencido: sigue sin autenticar (el 401 lo pone RespuestasSeguridad), sin lanzar excepción")
    void tokenVencido() throws Exception {
        when(jwt.leerClaims(anyString())).thenThrow(new ExpiredJwtException(null, null, "JWT expired"));

        filtro.doFilter(conToken(), new MockHttpServletResponse(), cadena);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(cadena.getRequest()).isNotNull();
        verify(usuarios, never()).findByCorreo(anyString());
    }

    @Test
    @DisplayName("Cuenta eliminada o desactivada: no se autentica aunque el token siga vigente")
    void cuentaDesactivada() throws Exception {
        tokenDe(CORREO);
        when(usuarios.findByCorreo(CORREO)).thenReturn(Optional.of(usuario(false)));

        filtro.doFilter(conToken(), new MockHttpServletResponse(), cadena);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(cadena.getRequest()).isNotNull();
    }

    @Test
    @DisplayName("Usuario que ya no existe: no se autentica")
    void usuarioInexistente() throws Exception {
        tokenDe(CORREO);
        when(usuarios.findByCorreo(CORREO)).thenReturn(Optional.empty());

        filtro.doFilter(conToken(), new MockHttpServletResponse(), cadena);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    @DisplayName("Sin cabecera Authorization: pasa de largo sin leer nada")
    void sinCabecera() throws Exception {
        filtro.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), cadena);

        assertThat(cadena.getRequest()).isNotNull();
        verify(jwt, never()).leerClaims(anyString());
    }

    private void tokenDe(String correo) {
        Claims claims = mock(Claims.class);
        when(claims.getSubject()).thenReturn(correo);
        when(jwt.leerClaims("abc.def.ghi")).thenReturn(claims);
    }

    private static MockHttpServletRequest conToken() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/usuarios/yo");
        req.addHeader("Authorization", "Bearer abc.def.ghi");
        return req;
    }

    private static Usuario usuario(boolean activo) {
        return Usuario.builder().id(UUID.randomUUID()).correo(CORREO).rol(RolUsuario.PACIENTE).estaActivo(activo).build();
    }
}
