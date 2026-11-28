package com.odontosystem.OdontoSystem.estado;

import com.odontosystem.OdontoSystem.estado.EstadoSistemaService.Nivel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Panel de estado: cada fuente por separado, los umbrales (los mismos de Grafana) y el estado general. */
class EstadoSistemaServiceTest {

    private final Clock reloj = Clock.fixed(Instant.parse("2026-11-28T20:00:00Z"), ZoneOffset.UTC);

    private EstadoSistemaService conRendimiento(Double p95, double errores) {
        MuestreoRendimiento muestreo = mock(MuestreoRendimiento.class);
        when(muestreo.actual()).thenReturn(new MuestreoRendimiento.Rendimiento(30, p95, errores, 200, 300));
        return new EstadoSistemaService(null, null, null, muestreo, null, reloj, Map.of());
    }

    @SuppressWarnings("unchecked")
    private static StringRedisTemplate redisQueResponde(String respuesta) {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisCallback.class), eq(true))).thenReturn(respuesta);
        return redis;
    }

    private static DataSource baseQueResponde(boolean valida) throws SQLException {
        DataSource ds = mock(DataSource.class);
        Connection conexion = mock(Connection.class);
        when(ds.getConnection()).thenReturn(conexion);
        when(conexion.isValid(anyInt())).thenReturn(valida);
        return ds;
    }

    // --- Rendimiento ---------------------------------------------------------------------------

    @Test
    @DisplayName("p95 < 1 s y < 1 % de errores → OK")
    void ok() {
        assertThat(conRendimiento(741.0, 0).rendimiento().nivel()).isEqualTo(Nivel.OK);
    }

    @Test
    @DisplayName("p95 ≥ 1 s o errores ≥ 1 % → ALERTA")
    void alerta() {
        assertThat(conRendimiento(1360.0, 0).rendimiento().nivel()).isEqualTo(Nivel.ALERTA);
        assertThat(conRendimiento(300.0, 1.5).rendimiento().nivel()).isEqualTo(Nivel.ALERTA);
    }

    @Test
    @DisplayName("p95 ≥ 2 s o errores ≥ 5 % → CRITICO (lo mismo que dispara la alerta de Grafana)")
    void critico() {
        assertThat(conRendimiento(2100.0, 0).rendimiento().nivel()).isEqualTo(Nivel.CRITICO);
        assertThat(conRendimiento(300.0, 6).rendimiento().nivel()).isEqualTo(Nivel.CRITICO);
    }

    @Test
    @DisplayName("Sin tráfico en la ventana → SIN_DATOS, no cuenta como problema")
    void sinTrafico() {
        var r = conRendimiento(null, 0).rendimiento();
        assertThat(r.nivel()).isEqualTo(Nivel.SIN_DATOS);
        assertThat(r.p95Ms()).isNull();
        assertThat(EstadoSistemaService.peor(List.of(Nivel.OK, Nivel.SIN_DATOS))).isEqualTo(Nivel.OK);
    }

    @Test
    @DisplayName("El estado general es el peor de todos")
    void peor() {
        assertThat(EstadoSistemaService.peor(List.of(Nivel.OK, Nivel.ALERTA))).isEqualTo(Nivel.ALERTA);
        assertThat(EstadoSistemaService.peor(List.of(Nivel.ALERTA, Nivel.CRITICO, Nivel.OK))).isEqualTo(Nivel.CRITICO);
    }

    // --- Base de datos -------------------------------------------------------------------------

    @Test
    @DisplayName("Base de datos: conexión válida → OK con su tiempo de respuesta")
    void baseOk() throws SQLException {
        var s = new EstadoSistemaService(baseQueResponde(true), null, null, null, null, reloj, Map.of());
        var servicio = s.baseDeDatos();
        assertThat(servicio.nivel()).isEqualTo(Nivel.OK);
        assertThat(servicio.latenciaMs()).isNotNull();
    }

    @Test
    @DisplayName("Base de datos: conexión no válida → CRITICO")
    void baseInvalida() throws SQLException {
        var s = new EstadoSistemaService(baseQueResponde(false), null, null, null, null, reloj, Map.of());
        assertThat(s.baseDeDatos().nivel()).isEqualTo(Nivel.CRITICO);
    }

    @Test
    @DisplayName("Base de datos: sin conexión → CRITICO, sin tiempo de respuesta")
    void baseCaida() throws SQLException {
        DataSource ds = mock(DataSource.class);
        when(ds.getConnection()).thenThrow(new SQLException("sin red"));
        var servicio = new EstadoSistemaService(ds, null, null, null, null, reloj, Map.of()).baseDeDatos();
        assertThat(servicio.nivel()).isEqualTo(Nivel.CRITICO);
        assertThat(servicio.latenciaMs()).isNull();
        assertThat(servicio.detalle()).contains("SQLException");
    }

    // --- Redis ---------------------------------------------------------------------------------

    @Test
    @DisplayName("Redis: responde PONG → OK")
    void redisOk() {
        var s = new EstadoSistemaService(null, null, redisQueResponde("PONG"), null, null, reloj, Map.of());
        assertThat(s.redis().nivel()).isEqualTo(Nivel.OK);
    }

    @Test
    @DisplayName("Redis: respuesta rara → CRITICO")
    void redisRaro() {
        var s = new EstadoSistemaService(null, null, redisQueResponde("???"), null, null, reloj, Map.of());
        assertThat(s.redis().nivel()).isEqualTo(Nivel.CRITICO);
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("Redis caído → ALERTA (la app sigue; la reserva usa solo la base)")
    void redisCaido() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisCallback.class), eq(true))).thenThrow(new IllegalStateException("sin red"));
        var servicio = new EstadoSistemaService(null, null, redis, null, null, reloj, Map.of()).redis();
        assertThat(servicio.nivel()).isEqualTo(Nivel.ALERTA);
        assertThat(servicio.latenciaMs()).isNull();
    }

    // --- Negocio -------------------------------------------------------------------------------

    @Test
    @DisplayName("Uso del sistema: un conteo por consulta; si una falla, solo esa queda vacía")
    void negocio() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Long.class))).thenReturn(7L);
        when(jdbc.queryForObject(contains("FROM usuarios"), eq(Long.class))).thenThrow(new IllegalStateException("tabla"));

        var n = new EstadoSistemaService(null, jdbc, null, null, null, reloj, Map.of()).negocio();

        assertThat(n.citasHoy()).isEqualTo(7L);
        assertThat(n.citasProximas()).isEqualTo(7L);
        assertThat(n.odontologosVerificados()).isEqualTo(7L);
        assertThat(n.pacientes()).isNull();
    }

    // --- Versión -------------------------------------------------------------------------------

    @Test
    @DisplayName("Versión: commit corto de Railway, o 'local' si no se desplegó desde GitHub")
    void version() {
        var enRailway = new EstadoSistemaService(null, null, null, null, null, reloj,
                Map.of("RAILWAY_GIT_COMMIT_SHA", "19c7caf0d3a1b2c4", "RAILWAY_GIT_BRANCH", "main",
                        "RAILWAY_GIT_COMMIT_MESSAGE", "docs(monitoreo): alertas"));
        assertThat(enRailway.version().commit()).isEqualTo("19c7caf");
        assertThat(enRailway.version().rama()).isEqualTo("main");
        assertThat(enRailway.version().mensaje()).isEqualTo("docs(monitoreo): alertas");

        var local = new EstadoSistemaService(null, null, null, null, null, reloj, Map.of());
        assertThat(local.version().commit()).isEqualTo("local");
    }

    // --- Todo junto ----------------------------------------------------------------------------

    private EstadoSistemaService completo(List<ClienteUptimeRobot.Monitor> monitores) throws SQLException {
        MuestreoRendimiento muestreo = mock(MuestreoRendimiento.class);
        when(muestreo.actual()).thenReturn(new MuestreoRendimiento.Rendimiento(40, 500.0, 0, 200, 300));
        ClienteUptimeRobot uptime = mock(ClienteUptimeRobot.class);
        when(uptime.consultar()).thenReturn(new ClienteUptimeRobot.Resultado("OK", monitores, reloj.instant()));
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Long.class))).thenReturn(3L);
        return new EstadoSistemaService(baseQueResponde(true), jdbc, redisQueResponde("PONG"), muestreo, uptime, reloj,
                Map.of());
    }

    @Test
    @DisplayName("Todo bien → estado general OK, con API, base y Redis")
    void obtenerTodoBien() throws SQLException {
        var monitor = new ClienteUptimeRobot.Monitor("OdontoSystem API", "ARRIBA", 100.0, 99.9, 99.9, 400, null);

        var estado = completo(List.of(monitor)).obtener();

        assertThat(estado.general()).isEqualTo(Nivel.OK);
        assertThat(estado.generadoEn()).isEqualTo(reloj.instant());
        assertThat(estado.servicios()).extracting(EstadoSistemaService.Servicio::nombre)
                .containsExactly("API", "Base de datos", "Redis");
        assertThat(estado.negocio().citasHoy()).isEqualTo(3L);
        assertThat(estado.disponibilidad().monitores()).hasSize(1);
    }

    @Test
    @DisplayName("Si UptimeRobot ve la web caída → estado general CRITICO aunque la API responda")
    void obtenerConWebCaida() throws SQLException {
        var caida = new ClienteUptimeRobot.Monitor("OdontoSystem Web", "CAIDO", 98.0, 99.0, 99.5, null, null);
        assertThat(completo(List.of(caida)).obtener().general()).isEqualTo(Nivel.CRITICO);
    }

    @Test
    @DisplayName("El controlador devuelve 200 y pide no guardar la respuesta en caché")
    void controlador() throws SQLException {
        var respuesta = new EstadoSistemaController(completo(List.of())).estado();
        assertThat(respuesta.getStatusCode().value()).isEqualTo(200);
        assertThat(respuesta.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(respuesta.getBody()).isNotNull();
    }
}
