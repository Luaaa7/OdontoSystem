package com.odontosystem.OdontoSystem.estado;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lo que el equipo crea y edita desde el panel de estado:
 * <ul>
 *   <li>Avisos para los usuarios (CRUD). La web y la app leen los vigentes en {@code GET /api/public/avisos}.</li>
 *   <li>Notas del equipo sobre cada caída de UptimeRobot (crear, editar y borrar).</li>
 *   <li>Umbrales del panel (ver y editar).</li>
 *   <li>Mensajes del chatbot ya revisados (marcar y desmarcar).</li>
 * </ul>
 * Las fechas de los avisos viajan como hora local de Lima ("2026-11-30T02:00"), igual que el campo del formulario.
 */
@Service
public class GestionPanelService {

    public enum Canal { WEB, APP }

    /** Lo que llega del formulario. */
    public record AvisoDatos(String titulo, String mensaje, String tipo, boolean web, boolean app, String desde,
                             String hasta) {}

    public record Aviso(long id, String titulo, String mensaje, String tipo, boolean web, boolean app, String desde,
                        String hasta) {}

    /** Lo que ve un usuario de la web o la app. */
    public record AvisoPublico(long id, String titulo, String mensaje, String tipo, Instant hasta) {}

    public record Umbrales(double p95AlertaMs, double p95CriticoMs, double erroresAlertaPct,
                           double erroresCriticoPct) {}

    public record Nota(String monitor, String inicio, String texto) {}

    public record Revision(String texto, boolean revisado) {}

    public static final Umbrales UMBRALES_POR_DEFECTO = new Umbrales(1000, 2000, 1, 5);

    static final Set<String> TIPOS = Set.of("MANTENIMIENTO", "INFORMATIVO", "URGENTE");
    static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");

    static final String SQL_AVISOS = """
            SELECT id, titulo, mensaje, tipo, mostrar_web, mostrar_app, desde, hasta
            FROM avisos_sistema ORDER BY desde DESC LIMIT 50
            """;
    static final String SQL_ACTIVOS = """
            SELECT id, titulo, mensaje, tipo, hasta FROM avisos_sistema
            WHERE desde <= now() AND hasta > now() AND (CASE WHEN ? THEN mostrar_app ELSE mostrar_web END)
            ORDER BY CASE tipo WHEN 'URGENTE' THEN 0 WHEN 'MANTENIMIENTO' THEN 1 ELSE 2 END, desde DESC
            LIMIT 3
            """;
    static final String SQL_CREAR = """
            INSERT INTO avisos_sistema (titulo, mensaje, tipo, mostrar_web, mostrar_app, desde, hasta)
            VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id
            """;
    static final String SQL_EDITAR = """
            UPDATE avisos_sistema SET titulo = ?, mensaje = ?, tipo = ?, mostrar_web = ?, mostrar_app = ?, desde = ?,
                   hasta = ?, actualizado_en = now()
            WHERE id = ?
            """;
    static final String SQL_BORRAR = "DELETE FROM avisos_sistema WHERE id = ?";
    static final String SQL_GUARDAR_NOTA = """
            INSERT INTO notas_caida (monitor, inicio, texto) VALUES (?, ?, ?)
            ON CONFLICT (monitor, inicio) DO UPDATE SET texto = EXCLUDED.texto, actualizado_en = now()
            """;
    static final String SQL_BORRAR_NOTA = "DELETE FROM notas_caida WHERE monitor = ? AND inicio = ?";
    static final String SQL_UMBRALES = "SELECT clave, valor FROM ajustes_panel";
    static final String SQL_GUARDAR_UMBRAL = """
            INSERT INTO ajustes_panel (clave, valor) VALUES (?, ?)
            ON CONFLICT (clave) DO UPDATE SET valor = EXCLUDED.valor, actualizado_en = now()
            """;
    static final String SQL_REVISADO = "INSERT INTO chatbot_revisados (texto) VALUES (?) ON CONFLICT (texto) DO NOTHING";
    static final String SQL_NO_REVISADO = "DELETE FROM chatbot_revisados WHERE texto = ?";

    private final JdbcTemplate jdbc;

    public GestionPanelService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---- Avisos ------------------------------------------------------------------------------

    public List<Aviso> avisos() {
        return jdbc.queryForList(SQL_AVISOS).stream().map(GestionPanelService::aviso).toList();
    }

    @Transactional
    public Aviso crear(AvisoDatos d) {
        Valido v = validar(d);
        Long id = jdbc.queryForObject(SQL_CREAR, Long.class, v.titulo(), v.mensaje(), v.tipo(), d.web(), d.app(),
                Timestamp.from(v.desde()), Timestamp.from(v.hasta()));
        return new Aviso(id == null ? 0 : id, v.titulo(), v.mensaje(), v.tipo(), d.web(), d.app(), horaLocal(v.desde()),
                horaLocal(v.hasta()));
    }

    @Transactional
    public Aviso editar(long id, AvisoDatos d) {
        Valido v = validar(d);
        int filas = jdbc.update(SQL_EDITAR, v.titulo(), v.mensaje(), v.tipo(), d.web(), d.app(),
                Timestamp.from(v.desde()), Timestamp.from(v.hasta()), id);
        if (filas == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Ese aviso ya no existe");
        }
        return new Aviso(id, v.titulo(), v.mensaje(), v.tipo(), d.web(), d.app(), horaLocal(v.desde()), horaLocal(v.hasta()));
    }

    @Transactional
    public void borrar(long id) {
        if (jdbc.update(SQL_BORRAR, id) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Ese aviso ya no existe");
        }
    }

    /** Avisos vigentes para la web o la app (máximo 3, los urgentes primero). */
    public List<AvisoPublico> activos(Canal canal) {
        return jdbc.queryForList(SQL_ACTIVOS, canal == Canal.APP).stream()
                .map(f -> new AvisoPublico(Semana.numero(f.get("id")), (String) f.get("titulo"),
                        (String) f.get("mensaje"), (String) f.get("tipo"), Semana.instante(f.get("hasta"))))
                .toList();
    }

    record Valido(String titulo, String mensaje, String tipo, Instant desde, Instant hasta) {}

    static Valido validar(AvisoDatos d) {
        String titulo = d.titulo() == null ? "" : d.titulo().strip();
        String mensaje = d.mensaje() == null ? "" : d.mensaje().strip();
        if (titulo.isEmpty() || titulo.length() > 80) {
            throw invalido("El título es obligatorio y tiene como máximo 80 caracteres");
        }
        if (mensaje.isEmpty() || mensaje.length() > 280) {
            throw invalido("El mensaje es obligatorio y tiene como máximo 280 caracteres");
        }
        if (d.tipo() == null || !TIPOS.contains(d.tipo())) {
            throw invalido("El tipo debe ser MANTENIMIENTO, INFORMATIVO o URGENTE");
        }
        if (!d.web() && !d.app()) {
            throw invalido("Elige dónde mostrarlo: web, app o ambas");
        }
        Instant desde = instante(d.desde());
        Instant hasta = instante(d.hasta());
        if (!hasta.isAfter(desde)) {
            throw invalido("La fecha «Hasta» debe ser posterior a «Desde»");
        }
        return new Valido(titulo, mensaje, d.tipo(), desde, hasta);
    }

    /** "2026-11-30T02:00" (hora de Lima) → instante. */
    static Instant instante(String local) {
        if (local == null) {
            throw invalido("Completa las fechas «Desde» y «Hasta»");
        }
        try {
            return LocalDateTime.parse(local, LOCAL).atZone(Semana.ZONA).toInstant();
        } catch (DateTimeParseException e) {
            throw invalido("Las fechas deben tener el formato AAAA-MM-DDTHH:MM");
        }
    }

    static String horaLocal(Instant instante) {
        return instante == null ? null : LOCAL.format(instante.atZone(Semana.ZONA));
    }

    static Aviso aviso(Map<String, Object> f) {
        return new Aviso(Semana.numero(f.get("id")), (String) f.get("titulo"), (String) f.get("mensaje"),
                (String) f.get("tipo"), Boolean.TRUE.equals(f.get("mostrar_web")),
                Boolean.TRUE.equals(f.get("mostrar_app")), horaLocal(Semana.instante(f.get("desde"))),
                horaLocal(Semana.instante(f.get("hasta"))));
    }

    // ---- Notas de caídas ----------------------------------------------------------------------

    public void guardarNota(Nota n) {
        String texto = n.texto() == null ? "" : n.texto().strip();
        if (texto.isEmpty() || texto.length() > 500) {
            throw invalido("La nota es obligatoria y tiene como máximo 500 caracteres");
        }
        jdbc.update(SQL_GUARDAR_NOTA, monitor(n.monitor()), Timestamp.from(inicio(n.inicio())), texto);
    }

    public void borrarNota(String monitor, String inicio) {
        jdbc.update(SQL_BORRAR_NOTA, monitor(monitor), Timestamp.from(inicio(inicio)));
    }

    private static String monitor(String monitor) {
        if (monitor == null || monitor.isBlank() || monitor.length() > 100) {
            throw invalido("Falta el monitor de la caída");
        }
        return monitor;
    }

    /** El inicio de la caída llega como lo envió el panel (ISO, en UTC). Se guarda al segundo. */
    private static Instant inicio(String inicio) {
        if (inicio == null) {
            throw invalido("Falta el inicio de la caída");
        }
        try {
            return Instant.parse(inicio).truncatedTo(ChronoUnit.SECONDS);
        } catch (DateTimeParseException e) {
            throw invalido("Falta el inicio de la caída");
        }
    }

    // ---- Umbrales -------------------------------------------------------------------------------

    public Umbrales umbrales() {
        return leerUmbrales(jdbc);
    }

    /** Lee los umbrales guardados; lo que falte (o si la base no responde) usa los valores por defecto. */
    static Umbrales leerUmbrales(JdbcTemplate jdbc) {
        Map<String, Double> v = new HashMap<>();
        try {
            for (Map<String, Object> f : jdbc.queryForList(SQL_UMBRALES)) {
                if (f.get("valor") instanceof Number n) {
                    v.put(String.valueOf(f.get("clave")), n.doubleValue());
                }
            }
        } catch (RuntimeException e) {
            return UMBRALES_POR_DEFECTO;
        }
        Umbrales d = UMBRALES_POR_DEFECTO;
        return new Umbrales(v.getOrDefault("p95_alerta_ms", d.p95AlertaMs()),
                v.getOrDefault("p95_critico_ms", d.p95CriticoMs()),
                v.getOrDefault("errores_alerta_pct", d.erroresAlertaPct()),
                v.getOrDefault("errores_critico_pct", d.erroresCriticoPct()));
    }

    @Transactional
    public Umbrales guardarUmbrales(Umbrales u) {
        if (u.p95AlertaMs() < 100 || u.erroresAlertaPct() < 0) {
            throw invalido("Los valores no pueden ser tan bajos");
        }
        if (u.p95CriticoMs() <= u.p95AlertaMs() || u.erroresCriticoPct() <= u.erroresAlertaPct()) {
            throw invalido("El valor crítico debe ser mayor que el de alerta");
        }
        if (u.p95CriticoMs() > 60_000 || u.erroresCriticoPct() > 100) {
            throw invalido("Revisa los valores: son demasiado altos");
        }
        jdbc.update(SQL_GUARDAR_UMBRAL, "p95_alerta_ms", u.p95AlertaMs());
        jdbc.update(SQL_GUARDAR_UMBRAL, "p95_critico_ms", u.p95CriticoMs());
        jdbc.update(SQL_GUARDAR_UMBRAL, "errores_alerta_pct", u.erroresAlertaPct());
        jdbc.update(SQL_GUARDAR_UMBRAL, "errores_critico_pct", u.erroresCriticoPct());
        return u;
    }

    // ---- Chatbot ------------------------------------------------------------------------------

    public void marcarRevisado(Revision r) {
        if (r.texto() == null || r.texto().isBlank() || r.texto().length() > 200) {
            throw invalido("Falta el mensaje");
        }
        jdbc.update(r.revisado() ? SQL_REVISADO : SQL_NO_REVISADO, r.texto());
    }

    private static ResponseStatusException invalido(String motivo) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, motivo);
    }
}
