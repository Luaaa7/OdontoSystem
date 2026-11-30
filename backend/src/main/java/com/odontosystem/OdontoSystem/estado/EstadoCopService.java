package com.odontosystem.OdontoSystem.estado;

import com.odontosystem.OdontoSystem.service.ClienteFactiliza;
import com.odontosystem.OdontoSystem.service.VerificacionColegiaturaService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Panel de estado, sección «Verificación COP»: cómo está funcionando el scraping del buscador del Colegio
 * Odontológico. Todo sale de la tabla {@code verificaciones_cop}, donde cada corrida deja su resultado.
 * <ul>
 *   <li>Cuántas búsquedas respondieron y cuántas quedaron sin respuesta (la página del COP no cargó).</li>
 *   <li>La salud del scraper según la última corrida: si la página respondió y si todavía tiene la tabla.</li>
 *   <li>Las últimas verificaciones, con el nombre y el COP recortados (el panel no necesita los datos completos).</li>
 * </ul>
 */
@Service
public class EstadoCopService {

    public record CupoReniec(long usadas, long limite) {}

    public record DiaCop(String fecha, long verificado, long noEncontrado, long sinRespuesta) {}

    public record Salud(boolean paginaResponde, boolean tablaEncontrada, Long ultimoTiempoMs, long derivadosReniec,
                        Instant revisadoEn) {}

    public record Verificacion(String odontologoId, Instant ejecutadoEn, String odontologo, String cop,
                               String resultado, String detalle, boolean reintentable) {}

    public record EstadoCop(int ventanaDias, long consultas, long respondieron, Long tiempoPromedioMs, long enEspera,
                            CupoReniec cupoReniec, List<DiaCop> porDia, Salud salud, List<Verificacion> recientes) {}

    static final String SQL_POR_DIA = """
            SELECT to_char((ejecutado_en AT TIME ZONE 'America/Lima')::date, 'YYYY-MM-DD') AS dia, resultado::text AS resultado, count(*) AS total
            FROM verificaciones_cop
            WHERE (ejecutado_en AT TIME ZONE 'America/Lima')::date >= (now() AT TIME ZONE 'America/Lima')::date - 6
            GROUP BY 1, 2
            """;

    static final String SQL_SEMANA = """
            SELECT avg(duracion_ms) AS promedio,
                   count(*) FILTER (WHERE detalle ILIKE '%RENIEC%') AS reniec
            FROM verificaciones_cop
            WHERE (ejecutado_en AT TIME ZONE 'America/Lima')::date >= (now() AT TIME ZONE 'America/Lima')::date - 6
            """;

    static final String SQL_EN_ESPERA = """
            SELECT count(*) FROM perfiles_odontologo
            WHERE estado_verificacion::text = 'PENDIENTE' AND desactivado_en IS NULL
            """;

    static final String SQL_RECIENTES = """
            SELECT v.odontologo_id::text AS odontologo_id, v.ejecutado_en, u.nombre_completo, v.numero_cop,
                   v.resultado::text AS resultado, v.detalle, v.duracion_ms,
                   p.estado_verificacion::text AS estado_perfil
            FROM verificaciones_cop v
            JOIN perfiles_odontologo p ON p.usuario_id = v.odontologo_id
            JOIN usuarios u ON u.id = p.usuario_id
            ORDER BY v.ejecutado_en DESC
            LIMIT 8
            """;

    private final JdbcTemplate jdbc;
    private final ClienteFactiliza reniec;
    private final VerificacionColegiaturaService verificacion;
    private final Clock clock;

    public EstadoCopService(JdbcTemplate jdbc, ClienteFactiliza reniec, VerificacionColegiaturaService verificacion,
                            Clock clock) {
        this.jdbc = jdbc;
        this.reniec = reniec;
        this.verificacion = verificacion;
        this.clock = clock;
    }

    public EstadoCop obtener() {
        Map<String, long[]> porDia = new LinkedHashMap<>();
        for (String d : Semana.fechas(clock)) {
            porDia.put(d, new long[3]);
        }
        long consultas = 0;
        long sinRespuesta = 0;
        for (Map<String, Object> fila : jdbc.queryForList(SQL_POR_DIA)) {
            long n = Semana.numero(fila.get("total"));
            int i = columna(String.valueOf(fila.get("resultado")));
            consultas += n;
            if (i == 2) {
                sinRespuesta += n;
            }
            long[] dia = porDia.get(String.valueOf(fila.get("dia")));
            if (dia != null) {
                dia[i] += n;
            }
        }
        List<DiaCop> dias = porDia.entrySet().stream()
                .map(e -> new DiaCop(Semana.mediodia(e.getKey()), e.getValue()[0], e.getValue()[1], e.getValue()[2]))
                .toList();

        Map<String, Object> semana = jdbc.queryForList(SQL_SEMANA).stream().findFirst().orElse(Map.of());
        Object promedio = semana.get("promedio");
        Long enEspera = jdbc.queryForObject(SQL_EN_ESPERA, Long.class);

        List<Map<String, Object>> filas = jdbc.queryForList(SQL_RECIENTES);
        List<Verificacion> recientes = filas.stream().map(EstadoCopService::verificacion).toList();

        return new EstadoCop(Semana.DIAS, consultas, consultas - sinRespuesta,
                promedio instanceof Number n ? Math.round(n.doubleValue()) : null,
                enEspera == null ? 0 : enEspera, cupo(), dias,
                salud(filas.isEmpty() ? null : filas.get(0), Semana.numero(semana.get("reniec"))), recientes);
    }

    /** Adelanta el siguiente intento de un odontólogo (misma regla que su botón: uno cada 10 minutos). */
    public void reintentar(UUID odontologoId) {
        verificacion.reintentarAhora(odontologoId);
    }

    /** 0 verificado · 1 no encontrado u observado · 2 sin respuesta. */
    static int columna(String resultado) {
        return switch (resultado) {
            case "VERIFICADO" -> 0;
            case "ERROR" -> 2;
            default -> 1;
        };
    }

    static String resultadoPanel(String resultado) {
        return switch (resultado) {
            case "VERIFICADO" -> "VERIFICADO";
            case "RECHAZADO" -> "NO_ENCONTRADO";
            case "ERROR" -> "SIN_RESPUESTA";
            default -> "OBSERVADO";
        };
    }

    static Verificacion verificacion(Map<String, Object> f) {
        String resultado = String.valueOf(f.get("resultado"));
        return new Verificacion(
                String.valueOf(f.get("odontologo_id")),
                Semana.instante(f.get("ejecutado_en")),
                nombreCorto((String) f.get("nombre_completo")),
                copOculto((String) f.get("numero_cop")),
                resultadoPanel(resultado),
                f.get("detalle") == null ? "" : String.valueOf(f.get("detalle")),
                "ERROR".equals(resultado) && "PENDIENTE".equals(f.get("estado_perfil")));
    }

    /** La última corrida dice si la página responde y si el scraper todavía la entiende. */
    static Salud salud(Map<String, Object> ultima, long derivadosReniec) {
        if (ultima == null) {
            return new Salud(true, true, null, derivadosReniec, null);
        }
        boolean error = "ERROR".equals(ultima.get("resultado"));
        boolean paginaCambio = VerificacionColegiaturaService.DETALLE_PAGINA_CAMBIO.equals(ultima.get("detalle"));
        Object ms = ultima.get("duracion_ms");
        return new Salud(!error || paginaCambio, !error, ms instanceof Number n ? n.longValue() : null,
                derivadosReniec, Semana.instante(ultima.get("ejecutado_en")));
    }

    CupoReniec cupo() {
        if (!reniec.configurado()) {
            return null;
        }
        String[] partes = reniec.resumenConsumo().split("/");
        try {
            return new CupoReniec(Long.parseLong(partes[0].strip()), Long.parseLong(partes[1].strip()));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** "ANA MARIA PEREZ ROJAS" → "Ana P.": suficiente para reconocerlo en el panel. */
    static String nombreCorto(String nombre) {
        if (nombre == null || nombre.isBlank()) {
            return "—";
        }
        String[] partes = nombre.strip().split("\\s+");
        String primero = capital(partes[0]);
        if (partes.length == 1) {
            return primero;
        }
        char inicial = Character.toUpperCase(partes[partes.length > 2 ? 2 : 1].charAt(0));
        return primero + " " + inicial + ".";
    }

    /** "01000" → "0•••0". */
    static String copOculto(String cop) {
        if (cop == null || cop.length() < 3) {
            return "•••";
        }
        return cop.charAt(0) + "•••" + cop.charAt(cop.length() - 1);
    }

    private static String capital(String palabra) {
        String p = palabra.toLowerCase(Locale.ROOT);
        return Character.toUpperCase(p.charAt(0)) + p.substring(1);
    }
}
