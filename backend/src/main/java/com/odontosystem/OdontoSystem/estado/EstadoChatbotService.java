package com.odontosystem.OdontoSystem.estado;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Panel de estado, sección «Chatbot»: qué le preguntan al bot, cuánto entiende y hasta dónde llegan en la reserva.
 * Sale de {@code sesiones_chat} (canal WEB o MOVIL) y {@code mensajes_chat} (la intención detectada en cada mensaje).
 * <ul>
 *   <li>El embudo cuenta conversaciones que tuvieron cada paso: buscar odontólogo, pedir agendar y reservar (el bot
 *       confirma la reserva con un mensaje que empieza con «¡Listo! Reservé tu cita»).</li>
 *   <li>Los mensajes no entendidos se agrupan y se les quitan números largos y correos, porque el panel no necesita
 *       datos personales para saber qué regla le falta al bot.</li>
 * </ul>
 */
@Service
public class EstadoChatbotService {

    public record DiaChat(String fecha, long web, long movil) {}

    public record Intencion(String intencion, long cantidad) {}

    public record Embudo(long abrieron, long buscaron, long pidieronAgendar, long reservaron) {}

    public record NoEntendido(String texto, long veces, boolean revisado) {}

    public record EstadoChatbot(int ventanaDias, long conversaciones, long web, long movil, long mensajes,
                                List<DiaChat> porDia, List<Intencion> intenciones, Embudo embudo,
                                List<NoEntendido> noEntendidos) {}

    static final String SQL_POR_DIA = """
            SELECT to_char((creado_en AT TIME ZONE 'America/Lima')::date, 'YYYY-MM-DD') AS dia, canal::text AS canal, count(*) AS total
            FROM sesiones_chat
            WHERE (creado_en AT TIME ZONE 'America/Lima')::date >= (now() AT TIME ZONE 'America/Lima')::date - 6
            GROUP BY 1, 2
            """;

    static final String SQL_INTENCIONES = """
            SELECT coalesce(intencion_detectada, 'DESCONOCIDA') AS intencion, count(*) AS total
            FROM mensajes_chat
            WHERE tipo_emisor::text = 'USUARIO' AND (creado_en AT TIME ZONE 'America/Lima')::date >= (now() AT TIME ZONE 'America/Lima')::date - 6
            GROUP BY 1
            ORDER BY 2 DESC
            """;

    static final String SQL_EMBUDO = """
            SELECT count(*) AS abrieron,
                   count(*) FILTER (WHERE EXISTS (SELECT 1 FROM mensajes_chat m WHERE m.sesion_id = s.id
                       AND m.tipo_emisor::text = 'USUARIO'
                       AND m.intencion_detectada IN ('BUSCAR_ODONTOLOGO', 'AGENDAR_CITA'))) AS buscaron,
                   count(*) FILTER (WHERE EXISTS (SELECT 1 FROM mensajes_chat m WHERE m.sesion_id = s.id
                       AND m.tipo_emisor::text = 'USUARIO' AND m.intencion_detectada = 'AGENDAR_CITA')) AS pidieron,
                   count(*) FILTER (WHERE EXISTS (SELECT 1 FROM mensajes_chat m WHERE m.sesion_id = s.id
                       AND m.tipo_emisor::text = 'BOT'
                       AND m.texto_mensaje LIKE '¡Listo! Reservé tu cita%')) AS reservaron
            FROM sesiones_chat s
            WHERE (s.creado_en AT TIME ZONE 'America/Lima')::date >= (now() AT TIME ZONE 'America/Lima')::date - 6
            """;

    static final String SQL_NO_ENTENDIDOS = """
            SELECT lower(btrim(texto_mensaje)) AS texto, count(*) AS veces
            FROM mensajes_chat
            WHERE tipo_emisor::text = 'USUARIO' AND intencion_detectada = 'DESCONOCIDA'
              AND length(btrim(texto_mensaje)) BETWEEN 2 AND 120
              AND (creado_en AT TIME ZONE 'America/Lima')::date >= (now() AT TIME ZONE 'America/Lima')::date - 6
            GROUP BY 1
            ORDER BY 2 DESC, 1
            LIMIT 10
            """;

    static final String SQL_REVISADOS = "SELECT texto FROM chatbot_revisados";

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public EstadoChatbotService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public EstadoChatbot obtener() {
        Map<String, long[]> porDia = new LinkedHashMap<>();
        for (String d : Semana.dias(clock)) {
            porDia.put(d, new long[2]);
        }
        long web = 0;
        long movil = 0;
        for (Map<String, Object> fila : jdbc.queryForList(SQL_POR_DIA)) {
            long n = Semana.numero(fila.get("total"));
            boolean esMovil = "MOVIL".equals(fila.get("canal"));
            if (esMovil) {
                movil += n;
            } else {
                web += n;
            }
            long[] dia = porDia.get(String.valueOf(fila.get("dia")));
            if (dia != null) {
                dia[esMovil ? 1 : 0] += n;
            }
        }
        List<DiaChat> dias = porDia.entrySet().stream()
                .map(e -> new DiaChat(Semana.mediodia(e.getKey()), e.getValue()[0], e.getValue()[1]))
                .toList();

        List<Intencion> intenciones = jdbc.queryForList(SQL_INTENCIONES).stream()
                .map(f -> new Intencion(String.valueOf(f.get("intencion")), Semana.numero(f.get("total"))))
                .toList();
        long mensajes = intenciones.stream().mapToLong(Intencion::cantidad).sum();

        Map<String, Object> e = jdbc.queryForList(SQL_EMBUDO).stream().findFirst().orElse(Map.of());
        Embudo embudo = new Embudo(Semana.numero(e.get("abrieron")), Semana.numero(e.get("buscaron")),
                Semana.numero(e.get("pidieron")), Semana.numero(e.get("reservaron")));

        Map<String, Long> agrupados = new LinkedHashMap<>();
        for (Map<String, Object> f : jdbc.queryForList(SQL_NO_ENTENDIDOS)) {
            agrupados.merge(sinDatosPersonales(String.valueOf(f.get("texto"))), Semana.numero(f.get("veces")), Long::sum);
        }
        java.util.Set<String> revisados = new java.util.HashSet<>(jdbc.queryForList(SQL_REVISADOS, String.class));
        List<NoEntendido> noEntendidos = agrupados.entrySet().stream()
                .map(x -> new NoEntendido(x.getKey(), x.getValue(), revisados.contains(x.getKey())))
                .toList();

        return new EstadoChatbot(Semana.DIAS, web + movil, web, movil, mensajes, dias, intenciones, embudo,
                noEntendidos);
    }

    /** Quita correos y números de 6 o más dígitos (DNI, teléfonos, tarjetas) de un mensaje. */
    static String sinDatosPersonales(String texto) {
        return texto.replaceAll("[^\\s@]++@\\S++", "[correo]")
                .replaceAll("\\d(?:[\\s-]?+\\d){5,}+", "[número]");
    }
}
