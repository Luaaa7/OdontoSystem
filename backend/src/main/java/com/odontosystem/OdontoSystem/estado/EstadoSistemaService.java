package com.odontosystem.OdontoSystem.estado;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.lang.management.ManagementFactory;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Arma la respuesta del panel de estado juntando cinco fuentes. Cada una se consulta por separado y, si falla, solo esa
 * parte sale en rojo: el panel tiene que seguir funcionando justo cuando algo está caído.
 * <ol>
 *   <li>Servicios: PostgreSQL (Supabase) y Redis (Upstash), con su tiempo de respuesta.</li>
 *   <li>Rendimiento de la API en los últimos 5 minutos ({@link MuestreoRendimiento}).</li>
 *   <li>Disponibilidad de la API y la web según UptimeRobot ({@link ClienteUptimeRobot}).</li>
 *   <li>Datos del negocio: citas de hoy, próximas y odontólogos verificados.</li>
 *   <li>Versión desplegada: commit de GitHub que Railway publicó y hace cuánto arrancó la API.</li>
 * </ol>
 * Los umbrales son los mismos del panel de Grafana (docs/MONITOREO.md): p95 ≥ 1 s alerta y ≥ 2 s crítico;
 * errores 5xx ≥ 1 % alerta y ≥ 5 % crítico.
 */
@Service
public class EstadoSistemaService {

    public enum Nivel { OK, ALERTA, CRITICO, SIN_DATOS }

    public record Servicio(String nombre, Nivel nivel, Long latenciaMs, String detalle) {}

    public record Rendimiento(Nivel nivel, double peticionesPorMinuto, Double p95Ms, double porcentajeErrores,
                              double promedioMs, long ventanaSegundos) {}

    public record Negocio(Long citasHoy, Long citasProximas, Long odontologosVerificados, Long pacientes) {}

    public record Version(String commit, String mensaje, String rama, Instant arrancoEn, long minutosEnLinea) {}

    public record Estado(Nivel general, Instant generadoEn, List<Servicio> servicios, Rendimiento rendimiento,
                         ClienteUptimeRobot.Resultado disponibilidad, Negocio negocio, Version version) {}

    static final String ZONA = "America/Lima";

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;
    private final MuestreoRendimiento muestreo;
    private final ClienteUptimeRobot uptimeRobot;
    private final Clock clock;
    private final Map<String, String> entorno;

    @Autowired
    public EstadoSistemaService(DataSource dataSource, JdbcTemplate jdbc, StringRedisTemplate redis,
                                MuestreoRendimiento muestreo, ClienteUptimeRobot uptimeRobot, Clock clock) {
        this(dataSource, jdbc, redis, muestreo, uptimeRobot, clock, System.getenv());
    }

    EstadoSistemaService(DataSource dataSource, JdbcTemplate jdbc, StringRedisTemplate redis,
                         MuestreoRendimiento muestreo, ClienteUptimeRobot uptimeRobot, Clock clock,
                         Map<String, String> entorno) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
        this.redis = redis;
        this.muestreo = muestreo;
        this.uptimeRobot = uptimeRobot;
        this.clock = clock;
        this.entorno = entorno;
    }

    public Estado obtener() {
        List<Servicio> servicios = new ArrayList<>();
        servicios.add(new Servicio("API", Nivel.OK, 0L, "Respondiendo"));
        servicios.add(baseDeDatos());
        servicios.add(redis());

        Rendimiento rendimiento = rendimiento();
        ClienteUptimeRobot.Resultado disponibilidad = uptimeRobot.consultar();

        List<Nivel> niveles = new ArrayList<>(servicios.stream().map(Servicio::nivel).toList());
        niveles.add(rendimiento.nivel());
        disponibilidad.monitores().stream()
                .filter(m -> "CAIDO".equals(m.estado()))
                .forEach(m -> niveles.add(Nivel.CRITICO));

        return new Estado(peor(niveles), clock.instant(), servicios, rendimiento, disponibilidad, negocio(), version());
    }

    Servicio baseDeDatos() {
        long inicio = System.nanoTime();
        try (Connection c = dataSource.getConnection()) {
            boolean valida = c.isValid(2);
            long ms = Duration.ofNanos(System.nanoTime() - inicio).toMillis();
            return valida
                    ? new Servicio("Base de datos", ms >= 1000 ? Nivel.ALERTA : Nivel.OK, ms, "PostgreSQL (Supabase)")
                    : new Servicio("Base de datos", Nivel.CRITICO, ms, "La conexión no es válida");
        } catch (SQLException | RuntimeException e) {
            return new Servicio("Base de datos", Nivel.CRITICO, null, "Sin conexión: " + e.getClass().getSimpleName());
        }
    }

    Servicio redis() {
        long inicio = System.nanoTime();
        try {
            String respuesta = redis.execute(conexion -> conexion.ping(), true);
            long ms = Duration.ofNanos(System.nanoTime() - inicio).toMillis();
            return "PONG".equalsIgnoreCase(respuesta)
                    ? new Servicio("Redis", ms >= 500 ? Nivel.ALERTA : Nivel.OK, ms, "Upstash: candado de reservas y login")
                    : new Servicio("Redis", Nivel.CRITICO, ms, "Respuesta inesperada");
        } catch (RuntimeException e) {
            // Sin Redis la app sigue (ComprobacionRedis), pero pierde el candado de reservas: es alerta, no caída.
            return new Servicio("Redis", Nivel.ALERTA, null, "Sin conexión: la reserva usa solo la base de datos");
        }
    }

    Rendimiento rendimiento() {
        MuestreoRendimiento.Rendimiento r = muestreo.actual();
        Nivel nivel;
        if (r.p95Ms() == null) {
            nivel = Nivel.SIN_DATOS;
        } else if (r.p95Ms() >= 2000 || r.porcentajeErrores() >= 5) {
            nivel = Nivel.CRITICO;
        } else if (r.p95Ms() >= 1000 || r.porcentajeErrores() >= 1) {
            nivel = Nivel.ALERTA;
        } else {
            nivel = Nivel.OK;
        }
        return new Rendimiento(nivel, redondear(r.peticionesPorMinuto()), r.p95Ms() == null ? null : redondear(r.p95Ms()),
                redondear(r.porcentajeErrores()), redondear(r.promedioMs()), r.ventanaSegundos());
    }

    Negocio negocio() {
        return new Negocio(
                contar("""
                        SELECT count(*) FROM citas
                        WHERE (inicio_programado AT TIME ZONE '%s')::date = (now() AT TIME ZONE '%s')::date
                          AND estado::text IN ('PENDIENTE_CONFIRMACION', 'CONFIRMADA', 'COMPLETADA')
                        """.formatted(ZONA, ZONA)),
                contar("""
                        SELECT count(*) FROM citas
                        WHERE inicio_programado > now() AND estado::text IN ('PENDIENTE_CONFIRMACION', 'CONFIRMADA')
                        """),
                contar("SELECT count(*) FROM perfiles_odontologo WHERE estado_verificacion::text = 'VERIFICADO'"),
                contar("SELECT count(*) FROM usuarios WHERE rol::text = 'PACIENTE'"));
    }

    private Long contar(String sql) {
        return intentar(() -> jdbc.queryForObject(sql, Long.class));
    }

    Version version() {
        long arranque = ManagementFactory.getRuntimeMXBean().getStartTime();
        Instant arrancoEn = Instant.ofEpochMilli(arranque);
        String sha = entorno.getOrDefault("RAILWAY_GIT_COMMIT_SHA", "");
        return new Version(
                sha.isBlank() ? "local" : sha.substring(0, Math.min(7, sha.length())),
                entorno.getOrDefault("RAILWAY_GIT_COMMIT_MESSAGE", ""),
                entorno.getOrDefault("RAILWAY_GIT_BRANCH", ""),
                arrancoEn,
                Math.max(0, Duration.between(arrancoEn, clock.instant()).toMinutes()));
    }

    static Nivel peor(List<Nivel> niveles) {
        if (niveles.contains(Nivel.CRITICO)) return Nivel.CRITICO;
        if (niveles.contains(Nivel.ALERTA)) return Nivel.ALERTA;
        return Nivel.OK;
    }

    private static <T> T intentar(Supplier<T> s) {
        try {
            return s.get();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static double redondear(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
