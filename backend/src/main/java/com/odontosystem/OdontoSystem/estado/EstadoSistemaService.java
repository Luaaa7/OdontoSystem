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
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
 *   <li>Uso por canal: inicios de sesión de la última semana según desde dónde entraron (web en computadora, web en
 *       celular o app Android) y celulares con la app registrada.</li>
 * </ol>
 * Los umbrales son los mismos del panel de Grafana (docs/MONITOREO.md): p95 ≥ 1 s alerta y ≥ 2 s crítico;
 * errores 5xx ≥ 1 % alerta y ≥ 5 % crítico.
 */
@Service
public class EstadoSistemaService {

    public enum Nivel { OK, ALERTA, CRITICO, SIN_DATOS }

    public record Servicio(String nombre, Nivel nivel, Long latenciaMs, String detalle) {}

    /** Un punto de la gráfica de velocidad del panel (cada 30 s). */
    public record PuntoRendimiento(Instant en, Double p95Ms, double peticionesPorMinuto) {}

    public record Rendimiento(Nivel nivel, double peticionesPorMinuto, Double p95Ms, double porcentajeErrores,
                              double promedioMs, long ventanaSegundos, List<PuntoRendimiento> historial) {}

    /** Inicios de sesión de un día por canal. {@code fecha}: mediodía de ese día en Lima (ISO), para que no cambie de día. */
    public record CanalDia(String fecha, long webComputadora, long webCelular, long appAndroid) {}

    public record Canales(int ventanaDias, long webComputadora, long webCelular, long appAndroid, Long dispositivosApp,
                          Long dispositivosActivos, List<CanalDia> porDia) {}

    public record Negocio(Long citasHoy, Long citasProximas, Long odontologosVerificados, Long pacientes) {}

    public record Version(String commit, String mensaje, String rama, Instant arrancoEn, long minutosEnLinea) {}

    public record Estado(Nivel general, Instant generadoEn, List<Servicio> servicios, Rendimiento rendimiento,
                         ClienteUptimeRobot.Resultado disponibilidad, Negocio negocio, Version version,
                         Canales canales) {}

    static final String ZONA = "America/Lima";
    static final int DIAS_CANALES = 7;

    /**
     * Inicios de sesión por día y canal. Cada inicio de sesión crea un token de refresco; al renovarlo se crea otro que
     * reemplaza al anterior, así que solo se cuentan los tokens que no reemplazan a ninguno (los del login).
     * La app Android usa CapacitorHttp, cuyo User-Agent empieza con "Dalvik/".
     */
    static final String SQL_CANALES = """
            SELECT to_char((t.fecha_creacion AT TIME ZONE '%1$s')::date, 'YYYY-MM-DD') AS dia,
                   CASE WHEN t.user_agent ILIKE 'Dalvik/%%' THEN 'APP'
                        WHEN t.user_agent ~* '(mobile|android|iphone)' THEN 'CELULAR'
                        ELSE 'COMPUTADORA' END AS canal,
                   count(*) AS total
            FROM tokens_refresco t
            WHERE (t.fecha_creacion AT TIME ZONE '%1$s')::date >= (now() AT TIME ZONE '%1$s')::date - %2$d
              AND NOT EXISTS (SELECT 1 FROM tokens_refresco p WHERE p.reemplazado_por = t.id)
            GROUP BY 1, 2
            """.formatted(ZONA, DIAS_CANALES - 1);

    static final String SQL_DISPOSITIVOS = """
            SELECT count(*) AS total,
                   count(*) FILTER (WHERE ultima_actividad_en >= now() - interval '7 days') AS activos
            FROM dispositivos_usuario
            """;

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
        ClienteUptimeRobot.Resultado disponibilidad = conNotas(uptimeRobot.consultar());

        List<Nivel> niveles = new ArrayList<>(servicios.stream().map(Servicio::nivel).toList());
        niveles.add(rendimiento.nivel());
        disponibilidad.monitores().stream()
                .filter(m -> "CAIDO".equals(m.estado()))
                .forEach(m -> niveles.add(Nivel.CRITICO));

        return new Estado(peor(niveles), clock.instant(), servicios, rendimiento, disponibilidad, negocio(), version(),
                canales());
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

    /** Umbrales guardados en el panel (por defecto: 1 s y 1 % para alerta, 2 s y 5 % para crítico). */
    Rendimiento rendimiento() {
        GestionPanelService.Umbrales u = GestionPanelService.leerUmbrales(jdbc);
        MuestreoRendimiento.Rendimiento r = muestreo.actual();
        Nivel nivel;
        if (r.p95Ms() == null) {
            nivel = Nivel.SIN_DATOS;
        } else if (r.p95Ms() >= u.p95CriticoMs() || r.porcentajeErrores() >= u.erroresCriticoPct()) {
            nivel = Nivel.CRITICO;
        } else if (r.p95Ms() >= u.p95AlertaMs() || r.porcentajeErrores() >= u.erroresAlertaPct()) {
            nivel = Nivel.ALERTA;
        } else {
            nivel = Nivel.OK;
        }
        List<PuntoRendimiento> historial = muestreo.puntos().stream()
                .map(p -> new PuntoRendimiento(Instant.ofEpochMilli(p.instanteMs()),
                        p.p95Ms() == null ? null : redondear(p.p95Ms()), redondear(p.peticionesPorMinuto())))
                .toList();
        return new Rendimiento(nivel, redondear(r.peticionesPorMinuto()), r.p95Ms() == null ? null : redondear(r.p95Ms()),
                redondear(r.porcentajeErrores()), redondear(r.promedioMs()), r.ventanaSegundos(), historial);
    }

    static final String SQL_NOTAS = """
            SELECT monitor, inicio, texto FROM notas_caida WHERE inicio >= now() - interval '60 days'
            """;

    /** Agrega a cada caída la nota que dejó el equipo en el panel (si la base no responde, van sin notas). */
    ClienteUptimeRobot.Resultado conNotas(ClienteUptimeRobot.Resultado r) {
        if (r.monitores().isEmpty()) {
            return r;
        }
        List<Map<String, Object>> filas = intentar(() -> jdbc.queryForList(SQL_NOTAS));
        if (filas == null || filas.isEmpty()) {
            return r;
        }
        Map<String, String> notas = new LinkedHashMap<>();
        for (Map<String, Object> f : filas) {
            Instant inicio = Semana.instante(f.get("inicio"));
            if (inicio != null) {
                notas.put(f.get("monitor") + "|" + inicio.getEpochSecond(), String.valueOf(f.get("texto")));
            }
        }
        List<ClienteUptimeRobot.Monitor> monitores = r.monitores().stream().map(m -> {
            java.util.function.UnaryOperator<ClienteUptimeRobot.Caida> nota = c -> c == null ? null
                    : c.conNota(notas.get(m.nombre() + "|" + c.inicio().getEpochSecond()));
            return new ClienteUptimeRobot.Monitor(m.nombre(), m.estado(), m.disponibilidad24h(), m.disponibilidad7d(),
                    m.disponibilidad30d(), m.respuestaPromedioMs(), nota.apply(m.ultimaCaida()),
                    m.caidas().stream().map(nota).toList(), m.dias());
        }).toList();
        return new ClienteUptimeRobot.Resultado(r.estado(), monitores, r.consultadoEn());
    }

    /** Uso por canal de los últimos 7 días (hoy incluido). null si la base no respondió. */
    Canales canales() {
        ZoneId zona = ZoneId.of(ZONA);
        LocalDate hoy = LocalDate.ofInstant(clock.instant(), zona);
        Map<String, long[]> porDia = new LinkedHashMap<>();
        for (int i = DIAS_CANALES - 1; i >= 0; i--) {
            porDia.put(hoy.minusDays(i).toString(), new long[3]);
        }
        List<Map<String, Object>> filas = intentar(() -> jdbc.queryForList(SQL_CANALES));
        if (filas == null) {
            return null;
        }
        long[] total = new long[3];
        for (Map<String, Object> fila : filas) {
            long[] dia = porDia.get(String.valueOf(fila.get("dia")));
            if (dia == null) {
                continue;
            }
            int canal = switch (String.valueOf(fila.get("canal"))) {
                case "APP" -> 2;
                case "CELULAR" -> 1;
                default -> 0;
            };
            long n = numero(fila.get("total"));
            dia[canal] += n;
            total[canal] += n;
        }
        List<CanalDia> dias = porDia.entrySet().stream()
                .map(e -> new CanalDia(mediodia(e.getKey(), zona), e.getValue()[0], e.getValue()[1], e.getValue()[2]))
                .toList();
        List<Map<String, Object>> dispositivos = intentar(() -> jdbc.queryForList(SQL_DISPOSITIVOS));
        Map<String, Object> d = dispositivos == null || dispositivos.isEmpty() ? Map.of() : dispositivos.get(0);
        return new Canales(DIAS_CANALES, total[0], total[1], total[2],
                d.containsKey("total") ? numero(d.get("total")) : null,
                d.containsKey("activos") ? numero(d.get("activos")) : null, dias);
    }

    static String mediodia(String fecha, ZoneId zona) {
        return LocalDate.parse(fecha).atTime(12, 0).atZone(zona).toOffsetDateTime().toString();
    }

    private static long numero(Object valor) {
        return valor instanceof Number n ? n.longValue() : 0L;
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
