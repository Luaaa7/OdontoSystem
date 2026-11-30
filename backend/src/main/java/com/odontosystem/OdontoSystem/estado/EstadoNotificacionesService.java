package com.odontosystem.OdontoSystem.estado;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Panel de estado, sección «Notificaciones y constancias»: qué avisos salieron en los últimos 7 días.
 * <ul>
 *   <li>Correos y push salen de {@code registro_notificaciones}: el backend deja una fila por cada correo (salga
 *       bien o no) y por cada push que llegó a algún celular.</li>
 *   <li>Un fallo cuenta como «reenviado» si en las 48 horas siguientes al mismo usuario le llegó el mismo tipo de
 *       aviso por el mismo canal (por ejemplo, el recordatorio de 2 horas después del de 24 horas que falló).</li>
 *   <li>Constancias: pagos verificados en la semana, porque cada uno deja disponible su constancia en PDF.</li>
 *   <li>El análisis de librerías lo hace GitHub Actions; el backend no lo tiene, así que va vacío.</li>
 * </ul>
 */
@Service
public class EstadoNotificacionesService {

    public record DiaAvisos(String fecha, long correos, long push) {}

    public record Fallo(String que, String detalle, String en, boolean reenviado) {}

    public record Dependencias(String analizadoEn, int criticas, int altas, int medias, int bajas, int justificadas) {}

    public record EstadoNotificaciones(int ventanaDias, long correos, long push, long fallidos, long constancias,
                                       List<DiaAvisos> porDia, List<Fallo> fallos, Dependencias dependencias) {}

    static final String SQL_POR_DIA = """
            SELECT to_char((creado_en AT TIME ZONE 'America/Lima')::date, 'YYYY-MM-DD') AS dia, canal::text AS canal,
                   count(*) FILTER (WHERE estado::text <> 'FALLIDA') AS enviados,
                   count(*) FILTER (WHERE estado::text = 'FALLIDA') AS fallidos
            FROM registro_notificaciones
            WHERE (creado_en AT TIME ZONE 'America/Lima')::date >= (now() AT TIME ZONE 'America/Lima')::date - 6
            GROUP BY 1, 2
            """;

    static final String SQL_FALLOS = """
            SELECT r.tipo::text AS tipo, r.canal::text AS canal, u.rol::text AS rol, r.detalle, r.creado_en,
                   EXISTS (SELECT 1 FROM registro_notificaciones s
                           WHERE s.usuario_id = r.usuario_id AND s.tipo = r.tipo AND s.canal = r.canal
                             AND s.estado::text <> 'FALLIDA'
                             AND s.creado_en > r.creado_en AND s.creado_en <= r.creado_en + interval '48 hours') AS reenviado
            FROM registro_notificaciones r
            JOIN usuarios u ON u.id = r.usuario_id
            WHERE r.estado::text = 'FALLIDA'
              AND (r.creado_en AT TIME ZONE 'America/Lima')::date >= (now() AT TIME ZONE 'America/Lima')::date - 6
            ORDER BY r.creado_en DESC
            LIMIT 10
            """;

    static final String SQL_CONSTANCIAS = """
            SELECT count(*) FROM pagos
            WHERE verificado_en IS NOT NULL
              AND (verificado_en AT TIME ZONE 'America/Lima')::date >= (now() AT TIME ZONE 'America/Lima')::date - 6
            """;

    private static final Map<String, String> TIPOS = Map.of(
            "OTP", "Código de verificación",
            "RECORDATORIO_CITA", "Recordatorio de cita",
            "CONFIRMACION_PAGO", "Confirmación de pago",
            "AVISO_CANCELACION", "Cita cancelada",
            "AVISO_REPROGRAMACION", "Cita reprogramada",
            "ALERTA_STRIKE", "Alerta de strike");

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public EstadoNotificacionesService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public EstadoNotificaciones obtener() {
        Map<String, long[]> porDia = new LinkedHashMap<>();
        for (String d : Semana.fechas(clock)) {
            porDia.put(d, new long[2]);
        }
        long correos = 0;
        long push = 0;
        long fallidos = 0;
        for (Map<String, Object> fila : jdbc.queryForList(SQL_POR_DIA)) {
            long[] dia = porDia.get(String.valueOf(fila.get("dia")));
            if (dia == null) {
                continue;
            }
            long enviados = Semana.numero(fila.get("enviados"));
            fallidos += Semana.numero(fila.get("fallidos"));
            if ("PUSH".equals(fila.get("canal"))) {
                push += enviados;
                dia[1] += enviados;
            } else if ("EMAIL".equals(fila.get("canal"))) {
                correos += enviados;
                dia[0] += enviados;
            }
        }
        List<DiaAvisos> dias = porDia.entrySet().stream()
                .map(e -> new DiaAvisos(Semana.mediodia(e.getKey()), e.getValue()[0], e.getValue()[1]))
                .toList();
        List<Fallo> fallos = jdbc.queryForList(SQL_FALLOS).stream().map(EstadoNotificacionesService::fallo).toList();
        Long constancias = jdbc.queryForObject(SQL_CONSTANCIAS, Long.class);
        return new EstadoNotificaciones(Semana.DIAS, correos, push, fallidos, constancias == null ? 0 : constancias,
                dias, fallos, null);
    }

    private static Fallo fallo(Map<String, Object> f) {
        Instant en = Semana.instante(f.get("creado_en"));
        Object detalle = f.get("detalle");
        return new Fallo(que(String.valueOf(f.get("canal")), String.valueOf(f.get("tipo")), String.valueOf(f.get("rol"))),
                detalle == null ? "Sin detalle" : detalle.toString(), en == null ? null : en.toString(),
                Boolean.TRUE.equals(f.get("reenviado")));
    }

    /** «Correo «Recordatorio de cita» a un paciente», «Push «Cita cancelada» a un odontólogo». */
    static String que(String canal, String tipo, String rol) {
        String medio = switch (canal) {
            case "PUSH" -> "Push";
            case "WHATSAPP" -> "WhatsApp";
            case "SMS" -> "SMS";
            default -> "Correo";
        };
        String destinatario = switch (rol) {
            case "PACIENTE" -> " a un paciente";
            case "ODONTOLOGO" -> " a un odontólogo";
            default -> "";
        };
        return medio + " «" + TIPOS.getOrDefault(tipo, tipo) + "»" + destinatario;
    }
}
