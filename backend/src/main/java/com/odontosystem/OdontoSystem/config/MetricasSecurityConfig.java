package com.odontosystem.OdontoSystem.config;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfigurationSource;

/**
 * Monitoreo (S16): /actuator/prometheus lo lee Grafana Cloud y /api/estado (y sus secciones /api/estado/**) lo lee el
 * panel de estado del portal web.
 * Los dos exponen detalles internos (rutas, tiempos, memoria, servicios), así que tienen su propia cadena de seguridad,
 * evaluada antes que la de la API:
 * <ul>
 *   <li>HTTP Basic con un usuario propio (METRICAS_USUARIO / METRICAS_PASSWORD), no con las cuentas de la app:
 *       el AuthenticationManager es solo de esta cadena, sin el proveedor de usuarios de la base.</li>
 *   <li>Si no hay contraseña (o tiene menos de 16 caracteres), los dos endpoints quedan cerrados para todos.</li>
 *   <li>CORS: el panel /estado se abre desde la web en Vercel, así que esta cadena usa la misma configuración de
 *       orígenes permitidos que la API ({@link CorsConfig}).</li>
 * </ul>
 */
@Configuration
public class MetricasSecurityConfig {

    static final String RUTA = "/actuator/prometheus";
    static final String RUTA_ESTADO = "/api/estado";
    /** Secciones del panel (/api/estado/cop, /api/estado/chatbot, ...). */
    static final String RUTAS_ESTADO = "/api/estado/**";
    static final int LARGO_MINIMO = 16;

    @Bean
    @Order(1)
    public SecurityFilterChain cadenaMetricas(HttpSecurity http,
                                              @Value("${app.metricas.usuario:grafana}") String usuario,
                                              @Value("${app.metricas.password:}") String password,
                                              @Qualifier("corsConfigurationSource")
                                              ObjectProvider<CorsConfigurationSource> cors) throws Exception {
        // CSRF queda activo para /actuator/prometheus (Grafana solo hace GET). Las acciones del panel
        // (/api/estado/**) usan HTTP Basic sin sesión ni cookies: el navegador nunca envía esa credencial por su
        // cuenta desde otro sitio, que es el ataque que CSRF evita, y CORS solo deja llamar desde la web (S4502).
        http.securityMatcher(RUTA, RUTA_ESTADO, RUTAS_ESTADO)
                .csrf(c -> c.ignoringRequestMatchers(RUTAS_ESTADO))
                .formLogin(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        // Por nombre: Spring MVC también registra un CorsConfigurationSource (mvcHandlerMappingIntrospector),
        // así que pedirlo solo por tipo encontraría dos y la app no arrancaría.
        CorsConfigurationSource origenes = cors.getIfAvailable();
        if (origenes != null) {
            http.cors(c -> c.configurationSource(origenes));
        }

        if (usuario == null || usuario.isBlank() || password == null || password.length() < LARGO_MINIMO) {
            http.httpBasic(AbstractHttpConfigurer::disable)
                    .authorizeHttpRequests(a -> a.anyRequest().denyAll());
            return http.build();
        }

        BCryptPasswordEncoder codificador = new BCryptPasswordEncoder();
        InMemoryUserDetailsManager usuarios = new InMemoryUserDetailsManager(
                User.withUsername(usuario).password(codificador.encode(password)).roles("METRICAS").build());
        DaoAuthenticationProvider proveedor = new DaoAuthenticationProvider(usuarios);
        proveedor.setPasswordEncoder(codificador);

        http.authenticationManager(new ProviderManager(proveedor))
                .httpBasic(Customizer.withDefaults())
                .authorizeHttpRequests(a -> a.anyRequest().hasRole("METRICAS"));
        return http.build();
    }
}
