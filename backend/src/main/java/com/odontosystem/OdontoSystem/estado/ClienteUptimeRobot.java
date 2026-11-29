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
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

/**
 * Panel de estado: disponibilidad de la API y de la web según UptimeRobot (los mismos monitores que avisan por correo).
 * <ul>
 *   <li>Usa una llave de <b>solo lectura</b> (UPTIMEROBOT_API_KEY en Railway): con ella no se puede crear ni borrar
 *       monitores. Nunca sale del backend ni se escribe en los logs.</li>
 *   <li>El plan gratis permite pocas consultas por minuto, así que la respuesta se guarda 60 s y se reutiliza.</li>
 *   <li>Si la llave falta o UptimeRobot no responde, el panel lo muestra y sigue con el resto de datos.</li>
 *   <li>Para la gráfica de 30 días se piden 30 rangos (uno por día, en hora de Lima) con {@code custom_uptime_ranges}
 *       y las últimas caídas de los logs.</li>
 * </ul>
 */
@Component
public class ClienteUptimeRobot {

    private static final Logger log = LoggerFactory.getLogger(ClienteUptimeRobot.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    static final Duration VIGENCIA = Duration.ofSeconds(60);
    static final ZoneId ZONA = ZoneId.of("America/Lima");
    static final int DIAS = 30;
    static final int MAX_CAIDAS = 5;

    /** Última caída registrada por UptimeRobot. */
    /** {@code nota}: lo que escribió el equipo sobre esta caída en el panel (null si no hay). */
    public record Caida(Instant inicio, long duracionSegundos, String motivo, String nota) {

        public Caida(Instant inicio, long duracionSegundos, String motivo) {
            this(inicio, duracionSegundos, motivo, null);
        }

        Caida conNota(String texto) {
            return new Caida(inicio, duracionSegundos, motivo, texto);
        }
    }

    /** % en línea de un día. {@code fecha}: mediodía de ese día en Lima (ISO), para que no cambie de día. */
    public record Dia(String fecha, Double disponibilidad) {}

    /**
     * Un monitor: estado actual, % en línea en 1, 7 y 30 días, tiempo de respuesta promedio, últimas caídas (de la más
     * reciente a la más antigua) y el % de cada uno de los últimos 30 días (del más antiguo a hoy).
     */
    public record Monitor(String nombre, String estado, Double disponibilidad24h, Double disponibilidad7d,
                          Double disponibilidad30d, Integer respuestaPromedioMs, Caida ultimaCaida,
                          List<Caida> caidas, List<Dia> dias) {

        public Monitor(String nombre, String estado, Double disponibilidad24h, Double disponibilidad7d,
                       Double disponibilidad30d, Integer respuestaPromedioMs, Caida ultimaCaida) {
            this(nombre, estado, disponibilidad24h, disponibilidad7d, disponibilidad30d, respuestaPromedioMs,
                    ultimaCaida, ultimaCaida == null ? List.of() : List.of(ultimaCaida), List.of());
        }
    }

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
            form.add("logs_limit", "20");
            List<LocalDate> dias = ultimosDias(ahora);
            form.add("custom_uptime_ranges", rangos(dias));
            String cuerpo = api.post().uri("/v2/getMonitors")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(String.class);
            ultimaRespuesta = new Resultado("OK", leer(cuerpo, dias), ahora);
            return ultimaRespuesta;
        } catch (RuntimeException e) {
            log.warn("No se pudo consultar UptimeRobot: {}", e.getClass().getSimpleName());
            // Si hay datos recientes, se muestran aunque la consulta de ahora haya fallado.
            return ultimaRespuesta != null ? ultimaRespuesta : new Resultado("NO_DISPONIBLE", List.of(), ahora);
        }
    }

    /** Los últimos 30 días en Lima, del más antiguo a hoy. */
    static List<LocalDate> ultimosDias(Instant ahora) {
        LocalDate hoy = LocalDate.ofInstant(ahora, ZONA);
        List<LocalDate> dias = new ArrayList<>();
        for (int i = DIAS - 1; i >= 0; i--) {
            dias.add(hoy.minusDays(i));
        }
        return dias;
    }

    /** custom_uptime_ranges: "inicio_fin-inicio_fin-..." en segundos Unix, un rango por día. */
    static String rangos(List<LocalDate> dias) {
        StringJoiner j = new StringJoiner("-");
        for (LocalDate d : dias) {
            long inicio = d.atStartOfDay(ZONA).toEpochSecond();
            long fin = d.plusDays(1).atStartOfDay(ZONA).toEpochSecond() - 1;
            j.add(inicio + "_" + fin);
        }
        return j.toString();
    }

    static List<Monitor> leer(String cuerpo) {
        return leer(cuerpo, List.of());
    }

    /** Convierte la respuesta de getMonitors en la lista del panel. */
    static List<Monitor> leer(String cuerpo, List<LocalDate> dias) {
        List<Monitor> lista = new ArrayList<>();
        try {
            JsonNode raiz = JSON.readTree(cuerpo);
            if (!"ok".equals(raiz.path("stat").asText())) {
                throw new IllegalStateException("UptimeRobot respondió stat=" + raiz.path("stat").asText());
            }
            for (JsonNode m : raiz.path("monitors")) {
                String[] ratios = m.path("custom_uptime_ratio").asText("").split("-");
                List<Caida> caidas = caidas(m.path("logs"));
                lista.add(new Monitor(
                        m.path("friendly_name").asText(),
                        estado(m.path("status").asInt(-1)),
                        numero(ratios, 0), numero(ratios, 1), numero(ratios, 2),
                        m.hasNonNull("average_response_time")
                                ? (int) Math.round(m.path("average_response_time").asDouble()) : null,
                        caidas.isEmpty() ? null : caidas.get(0),
                        caidas,
                        porDia(m.path("custom_uptime_ranges").asText(""), dias)));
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

    /** Los logs vienen del más reciente al más antiguo; type 1 = caída. Se toman las últimas {@value #MAX_CAIDAS}. */
    static List<Caida> caidas(JsonNode logs) {
        List<Caida> lista = new ArrayList<>();
        for (JsonNode l : logs) {
            if (l.path("type").asInt() == 1 && lista.size() < MAX_CAIDAS) {
                String motivo = l.path("reason").path("detail").asText("");
                lista.add(new Caida(Instant.ofEpochSecond(l.path("datetime").asLong()), l.path("duration").asLong(),
                        motivo.isBlank() ? l.path("reason").path("code").asText("") : motivo));
            }
        }
        return lista;
    }

    /** Une los % de custom_uptime_ranges ("100.000-99.400-...") con sus días. Si no cuadran, no hay gráfica. */
    static List<Dia> porDia(String rangos, List<LocalDate> dias) {
        String[] partes = rangos.isBlank() ? new String[0] : rangos.split("-");
        if (dias.isEmpty() || partes.length != dias.size()) {
            return List.of();
        }
        List<Dia> lista = new ArrayList<>();
        for (int i = 0; i < dias.size(); i++) {
            lista.add(new Dia(dias.get(i).atTime(12, 0).atZone(ZONA).toOffsetDateTime().toString(), numero(partes, i)));
        }
        return lista;
    }
}
