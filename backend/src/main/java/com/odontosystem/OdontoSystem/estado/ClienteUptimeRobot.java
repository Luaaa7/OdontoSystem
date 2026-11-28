package com.odontosystem.OdontoSystem.estado;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Panel de estado: disponibilidad de la API y de la web según UptimeRobot (los mismos monitores que avisan por correo).
 * <ul>
 *   <li>Usa una llave de <b>solo lectura</b> (UPTIMEROBOT_API_KEY en Railway): con ella no se puede crear ni borrar
 *       monitores. Nunca sale del backend ni se escribe en los logs.</li>
 *   <li>El plan gratis permite pocas consultas por minuto, así que la respuesta se guarda 60 s y se reutiliza.</li>
 *   <li>Si la llave falta o UptimeRobot no responde, el panel lo muestra y sigue con el resto de datos.</li>
 * </ul>
 */
@Component
public class ClienteUptimeRobot {

    private static final Logger log = LoggerFactory.getLogger(ClienteUptimeRobot.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    static final Duration VIGENCIA = Duration.ofSeconds(60);

    /** Última caída registrada por UptimeRobot. */
    public record Caida(Instant inicio, long duracionSegundos, String motivo) {}

    /** Un monitor: estado actual, % en línea en 1, 7 y 30 días y tiempo de respuesta promedio. */
    public record Monitor(String nombre, String estado, Double disponibilidad24h, Double disponibilidad7d,
                          Double disponibilidad30d, Integer respuestaPromedioMs, Caida ultimaCaida) {}

    /** {@code estado}: OK, NO_CONFIGURADO o NO_DISPONIBLE. */
    public record Resultado(String estado, List<Monitor> monitores, Instant consultadoEn) {}

    private final RestClient api;
    private final String llave;
    private final Clock clock;
    private Resultado ultimaRespuesta;

    @Autowired
    public ClienteUptimeRobot(@Value("${app.uptimerobot.api-key:}") String llave,
                              @Value("${app.uptimerobot.url:https://api.uptimerobot.com}") String url,
                              Clock clock) {
        this(llave, RestClient.builder().baseUrl(url).requestFactory(conTiempos()), clock);
    }

    ClienteUptimeRobot(String llave, RestClient.Builder builder, Clock clock) {
        this.llave = llave == null ? "" : llave.strip();
        this.api = builder.build();
        this.clock = clock;
        if (this.llave.isEmpty()) {
            log.info("UptimeRobot no está configurado (falta UPTIMEROBOT_API_KEY): el panel no mostrará la disponibilidad");
        }
    }

    private static SimpleClientHttpRequestFactory conTiempos() {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(3));
        f.setReadTimeout(Duration.ofSeconds(5));
        return f;
    }

    public synchronized Resultado consultar() {
        if (llave.isEmpty()) {
            return new Resultado("NO_CONFIGURADO", List.of(), null);
        }
        Instant ahora = clock.instant();
        if (ultimaRespuesta != null && ultimaRespuesta.consultadoEn() != null
                && ultimaRespuesta.consultadoEn().plus(VIGENCIA).isAfter(ahora)) {
            return ultimaRespuesta;
        }
        try {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("api_key", llave);
            form.add("format", "json");
            form.add("custom_uptime_ratios", "1-7-30");
            form.add("response_times", "1");
            form.add("response_times_limit", "12");
            form.add("logs", "1");
            form.add("logs_limit", "10");
            String cuerpo = api.post().uri("/v2/getMonitors")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(String.class);
            ultimaRespuesta = new Resultado("OK", leer(cuerpo), ahora);
            return ultimaRespuesta;
        } catch (RuntimeException e) {
            log.warn("No se pudo consultar UptimeRobot: {}", e.getClass().getSimpleName());
            // Si hay datos recientes, se muestran aunque la consulta de ahora haya fallado.
            return ultimaRespuesta != null ? ultimaRespuesta : new Resultado("NO_DISPONIBLE", List.of(), ahora);
        }
    }

    /** Convierte la respuesta de getMonitors en la lista del panel. */
    static List<Monitor> leer(String cuerpo) {
        List<Monitor> lista = new ArrayList<>();
        try {
            JsonNode raiz = JSON.readTree(cuerpo);
            if (!"ok".equals(raiz.path("stat").asText())) {
                throw new IllegalStateException("UptimeRobot respondió stat=" + raiz.path("stat").asText());
            }
            for (JsonNode m : raiz.path("monitors")) {
                String[] ratios = m.path("custom_uptime_ratio").asText("").split("-");
                lista.add(new Monitor(
                        m.path("friendly_name").asText(),
                        estado(m.path("status").asInt(-1)),
                        numero(ratios, 0), numero(ratios, 1), numero(ratios, 2),
                        m.hasNonNull("average_response_time")
                                ? (int) Math.round(m.path("average_response_time").asDouble()) : null,
                        ultimaCaida(m.path("logs"))));
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Respuesta de UptimeRobot ilegible", e);
        }
        return lista;
    }

    /** Códigos de UptimeRobot: 0 pausado, 1 sin revisar aún, 2 arriba, 8 parece caído, 9 caído. */
    static String estado(int codigo) {
        return switch (codigo) {
            case 2 -> "ARRIBA";
            case 8, 9 -> "CAIDO";
            case 0 -> "PAUSADO";
            default -> "SIN_DATOS";
        };
    }

    private static Double numero(String[] partes, int i) {
        try {
            return i < partes.length && !partes[i].isBlank() ? Double.valueOf(partes[i]) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Los logs vienen del más reciente al más antiguo; type 1 = caída. */
    private static Caida ultimaCaida(JsonNode logs) {
        for (JsonNode l : logs) {
            if (l.path("type").asInt() == 1) {
                String motivo = l.path("reason").path("detail").asText("");
                return new Caida(Instant.ofEpochSecond(l.path("datetime").asLong()), l.path("duration").asLong(),
                        motivo.isBlank() ? l.path("reason").path("code").asText("") : motivo);
            }
        }
        return null;
    }
}
