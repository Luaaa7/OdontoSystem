package com.odontosystem.OdontoSystem.config;

import com.odontosystem.OdontoSystem.security.JwtAuthenticationFilter;
import com.odontosystem.OdontoSystem.security.RespuestasSeguridad;
import com.odontosystem.OdontoSystem.security.UsuarioDetailsService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.header.writers.StaticHeadersWriter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    /**
     * La API responde JSON; las únicas páginas que sirve (Swagger en local, /privacidad y /eliminar-cuenta)
     * cargan sus propios archivos. Nada puede incrustar la app en un iframe (frame-ancestors 'none').
     */
    static final String POLITICA_CSP = "default-src 'self'; script-src 'self' 'unsafe-inline'; "
            + "style-src 'self' 'unsafe-inline'; img-src 'self' data: https:; font-src 'self' data:; "
            + "connect-src 'self'; frame-ancestors 'none'; form-action 'self'; base-uri 'self'; object-src 'none'";

    /** La API no usa cámara, micrófono ni ubicación del navegador. */
    static final String POLITICA_PERMISOS = "camera=(), microphone=(), geolocation=(), payment=()";

    private final UsuarioDetailsService usuarioDetailsService;
    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final RespuestasSeguridad respuestasSeguridad;

    public SecurityConfig(UsuarioDetailsService usuarioDetailsService, JwtAuthenticationFilter jwtAuthenticationFilter,
                          RespuestasSeguridad respuestasSeguridad) {
        this.usuarioDetailsService = usuarioDetailsService;
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.respuestasSeguridad = respuestasSeguridad;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public DaoAuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(usuarioDetailsService);
        provider.setPasswordEncoder(passwordEncoder());
        return provider;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                // 1. Desactiva la página de login HTML por defecto
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                // 2. Desactiva CSRF (necesario para APIs REST que usarán JWT)
                .csrf(AbstractHttpConfigurer::disable)
                // 3. Configura las sesiones como sin estado (Stateless) para JWT
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                )
                // 4. CORS: deja que los frontends (web/app) llamen a la API desde el navegador.
                //    Los orígenes permitidos se configuran en CorsConfig (propiedad app.cors.allowed-origins).
                .cors(Customizer.withDefaults())
                // 4b. Cabeceras de seguridad (OWASP). Spring ya pone X-Content-Type-Options: nosniff,
                //     X-Frame-Options: DENY, Cache-Control y HSTS; aquí se agregan las que reporta OWASP ZAP:
                //     CSP (qué puede cargar una página), Referrer-Policy y Permissions-Policy.
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(POLITICA_CSP))
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy", POLITICA_PERMISOS))
                )
                // 5. Permite el acceso a las rutas de autenticación, públicas, Swagger y al manejo de errores
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/auth/**", "/api/public/**", "/error").permitAll()
                        // Página pública para eliminar la cuenta sin la app (requisito de Google Play)
                        .requestMatchers(HttpMethod.GET, "/eliminar-cuenta", "/eliminar-cuenta.html", "/privacidad").permitAll()
                        // Avisos de la pasarela: los manda Mercado Pago sin token; se verifican consultando la orden a Mercado Pago
                        .requestMatchers(HttpMethod.POST, "/api/pagos/webhook/**").permitAll()
                        .requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**").permitAll()
                        // Documentos y fotos del consultorio: solo odontólogos
                        .requestMatchers("/api/odontologos/yo/**").hasRole("ODONTOLOGO")
                        // Buscador, perfil público y catálogos: sin login (el paciente explora antes de registrarse)
                        .requestMatchers(HttpMethod.GET, "/api/odontologos", "/api/odontologos/*",
                                "/api/odontologos/*/disponibilidad", "/api/odontologos/*/resenas", "/api/catalogos/**").permitAll()
                        // Solo un paciente reserva
                        .requestMatchers(HttpMethod.POST, "/api/citas", "/api/citas/*/pagar", "/api/citas/*/resena",
                                "/api/citas/*/apelacion", "/api/citas/*/asistencia", "/api/citas/*/reprogramar",
                                "/api/citas/*/propuesta/aceptar", "/api/citas/*/propuesta/rechazar").hasRole("PACIENTE")
                        // Cambios de horario que propuso el odontólogo: los responde el paciente
                        .requestMatchers(HttpMethod.GET, "/api/citas/mias/propuestas").hasRole("PACIENTE")
                        // Reseñas: solo el paciente califica y ve sus citas por calificar
                        .requestMatchers(HttpMethod.PATCH, "/api/citas/*/resena").hasRole("PACIENTE")
                        .requestMatchers(HttpMethod.GET, "/api/citas/por-resenar").hasRole("PACIENTE")
                        // Historia clínica: la escribe el odontólogo de la cita; el paciente ve todo su historial
                        .requestMatchers(HttpMethod.POST, "/api/citas/*/historia").hasRole("ODONTOLOGO")
                        .requestMatchers(HttpMethod.GET, "/api/historias/mias").hasRole("PACIENTE")
                        .requestMatchers(HttpMethod.GET, "/api/usuarios/yo/reputacion").hasRole("PACIENTE")
                        // Detalle de un paciente: solo un odontólogo que lo atendió (el servicio verifica la cita)
                        .requestMatchers(HttpMethod.GET, "/api/pacientes/*").hasRole("ODONTOLOGO")
                        // Railway consulta este endpoint para saber si la app está viva
                        .requestMatchers("/actuator/health").permitAll()
                        .anyRequest().authenticated()
                )
                // 401 sin token o con token vencido; 403 si el rol no alcanza (ambos en JSON)
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(respuestasSeguridad)
                        .accessDeniedHandler(respuestasSeguridad)
                )
                // 6. Inserta el filtro JWT antes del filtro estándar de autenticación por formulario
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}