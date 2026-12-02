package com.odontosystem.OdontoSystem.estado;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Recibe lo que mide la web en el navegador de cada usuario y lo guarda para el panel de estado (sección «Web y app»).
 * <p>
 * Llega como un JSON pequeño, enviado con {@code navigator.sendBeacon} al salir de cada página:
 * <ul>
 *   <li>{@code {"tipo":"vitals","ruta":"/paciente/catalogo","lcp_ms":1800,"inp_ms":120,"cls":0.02}}</li>
 *   <li>{@code {"tipo":"error","ruta":"/paciente/agendar","mensaje":"TypeError: ..."}}</li>
 *   <li>La app (Android) manda los mismos errores con {@code "canal":"app"} y, al abrirse, su versión:
 *       {@code {"tipo":"app","version":"1.6","dispositivo":"<uuid al azar>"}}</li>
 * </ul>
 * Como cualquiera puede llamarlo, no se confía en nada: la ruta se reduce a la parte fija (los ids se cambian por
 * {@code :id}), el mensaje pierde correos, números largos y URL, los valores fuera de rango se rechazan y el
 * navegador se deduce del User-Agent, no de lo que diga el JSON. No se guarda la IP ni quién era el usuario.
 */
@Service
public class TelemetriaWebService {

    /** Más que esto no es una medición de la web. */
    static final int MAX_CUERPO = 4_000;
    static final int MAX_MS = 60_000;
    static final int MAX_MENSAJE = 300;
    static final int MAX_RUTA = 120;

    static final String SQL_VITALS = "INSERT INTO web_vitals (ruta, lcp_ms, inp_ms, cls, navegador) VALUES (?, ?, ?, ?, ?)";
    static final String SQL_ERROR = "INSERT INTO errores_web (mensaje, ruta, navegador) VALUES (?, ?, ?)";
    static final String SQL_LIMPIAR_VITALS = "DELETE FROM web_vitals WHERE creado_en < now() - interval '30 days'";
    static final String SQL_LIMPIAR_ERRORES = "DELETE FROM errores_web WHERE creado_en < now() - interval '30 days'";
    /** Un celular = una fila: si ya estaba, se actualiza su versión y cuándo se vio. */
    static final String SQL_APP = """
            INSERT INTO app_versiones (dispositivo, version) VALUES (?, ?)
            ON CONFLICT (dispositivo) DO UPDATE SET version = EXCLUDED.version, visto_en = now()
            """;
    static final String SQL_LIMPIAR_APP = "DELETE FROM app_versiones WHERE visto_en < now() - interval '30 days'";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern UUID = Pattern.compile(
            "[0-9a-fA-F]{8}+-[0-9a-fA-F]{4}+-[0-9a-fA-F]{4}+-[0-9a-fA-F]{4}+-[0-9a-fA-F]{12}+");
    private static final Pattern RUTA_VALIDA = Pattern.compile("[A-Za-z0-9/_.:-]++");
    private static final Pattern VERSION = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){1,2}");

    private final JdbcTemplate jdbc;

    public TelemetriaWebService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Valida y guarda un evento. 400 si el JSON no sirve. */
    public void registrar(String cuerpo, String userAgent) {
        if (cuerpo == null || cuerpo.isBlank() || cuerpo.length() > MAX_CUERPO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Evento vacío o demasiado grande");
        }
        JsonNode evento;
        try {
            evento = JSON.readTree(cuerpo);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El evento no es JSON");
        }
        if (evento == null || !evento.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El evento no es JSON");
        }
        String ruta = ruta(evento.path("ruta").asText(""));
        boolean desdeApp = "app".equals(evento.path("canal").asText(""));
        String navegador = desdeApp ? app(userAgent) : navegador(userAgent);
        switch (evento.path("tipo").asText("")) {
            case "vitals" -> {
                Integer lcp = milisegundos(evento.get("lcp_ms"));
                Integer inp = milisegundos(evento.get("inp_ms"));
                Double cls = desplazamiento(evento.get("cls"));
                if (lcp == null && inp == null && cls == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sin mediciones válidas");
                }
                jdbc.update(SQL_VITALS, ruta, lcp, inp, cls, navegador);
            }
            case "error" -> {
                String mensaje = mensaje(evento.path("mensaje").asText(""));
                if (mensaje.isEmpty()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Error sin mensaje");
                }
                jdbc.update(SQL_ERROR, mensaje, ruta, navegador);
            }
            case "app" -> {
                String version = evento.path("version").asText("").strip();
                String dispositivo = evento.path("dispositivo").asText("").strip().toLowerCase(Locale.ROOT);
                if (!VERSION.matcher(version).matches() || !UUID.matcher(dispositivo).matches()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Versión o dispositivo inválidos");
                }
                jdbc.update(SQL_APP, dispositivo, version);
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "tipo debe ser vitals, error o app");
        }
    }

    /** Todos los días a las 4:20 de Lima borra lo que tiene más de 30 días. */
    @Scheduled(cron = "0 20 4 * * *", zone = "America/Lima")
    public void limpiar() {
        jdbc.update(SQL_LIMPIAR_VITALS);
        jdbc.update(SQL_LIMPIAR_ERRORES);
        jdbc.update(SQL_LIMPIAR_APP);
    }

    /** Errores de la app: «App Android» o «App iPhone», para separarlos de los de la web en el panel. */
    static String app(String userAgent) {
        String ua = userAgent == null ? "" : userAgent.toLowerCase(Locale.ROOT);
        return ua.contains("iphone") || ua.contains("ipad") ? "App iPhone" : "App Android";
    }

    /** Solo el camino, sin consulta ni #, con los ids cambiados por :id. Lo que no parezca una ruta queda como /otra. */
    static String ruta(String valor) {
        String r = valor.strip();
        int corte = indiceCorte(r);
        if (corte >= 0) {
            r = r.substring(0, corte);
        }
        if (!r.startsWith("/") || r.length() > 500) {
            return "/otra";
        }
        StringBuilder limpia = new StringBuilder();
        for (String parte : r.split("/")) {
            if (parte.isEmpty()) {
                continue;
            }
            boolean esId = UUID.matcher(parte).matches() || parte.chars().allMatch(Character::isDigit)
                    || parte.length() > 30;
            limpia.append('/').append(esId ? ":id" : parte);
        }
        String resultado = limpia.isEmpty() ? "/" : limpia.toString();
        if (resultado.length() > MAX_RUTA || !RUTA_VALIDA.matcher(resultado).matches()) {
            return "/otra";
        }
        return resultado;
    }

    private static int indiceCorte(String r) {
        int q = r.indexOf('?');
        int h = r.indexOf('#');
        if (q < 0) {
            return h;
        }
        return h < 0 ? q : Math.min(q, h);
    }

    /** Sin correos, números de 6 o más dígitos ni URL (pueden traer tokens); una sola línea y como máximo 300. */
    static String mensaje(String valor) {
        String m = DatosPersonales.ocultar(valor.replaceAll("\\s++", " ").strip()
                .replaceAll("https?+://\\S++", "[url]"));
        return m.length() <= MAX_MENSAJE ? m : m.substring(0, MAX_MENSAJE - 1) + "…";
    }

    /** «Chrome», «Safari iPhone», «Firefox Android»…: suficiente para saber dónde falla, sin versión ni sistema exacto. */
    static String navegador(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return "Desconocido";
        }
        String ua = userAgent.toLowerCase(Locale.ROOT);
        String nombre;
        if (ua.contains("edg/")) {
            nombre = "Edge";
        } else if (ua.contains("opr/") || ua.contains("opera")) {
            nombre = "Opera";
        } else if (ua.contains("samsungbrowser")) {
            nombre = "Samsung Internet";
        } else if (ua.contains("firefox/") || ua.contains("fxios")) {
            nombre = "Firefox";
        } else if (ua.contains("chrome/") || ua.contains("crios")) {
            nombre = "Chrome";
        } else if (ua.contains("safari/")) {
            nombre = "Safari";
        } else {
            nombre = "Otro";
        }
        if (ua.contains("iphone") || ua.contains("ipad")) {
            return nombre + " iPhone";
        }
        return ua.contains("android") ? nombre + " Android" : nombre;
    }

    private static Integer milisegundos(JsonNode valor) {
        if (valor == null || !valor.isNumber()) {
            return null;
        }
        double ms = valor.asDouble();
        return ms >= 0 && ms <= MAX_MS ? (int) Math.round(ms) : null;
    }

    private static Double desplazamiento(JsonNode valor) {
        if (valor == null || !valor.isNumber()) {
            return null;
        }
        double cls = valor.asDouble();
        return cls >= 0 && cls <= 100 ? Math.round(cls * 1000) / 1000.0 : null;
    }
}
