package com.odontosystem.OdontoSystem.estado;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Panel de estado: lectura de la respuesta de UptimeRobot (getMonitors) y su caché de 60 s. */
class ClienteUptimeRobotTest {

    static final String RESPUESTA = """
            {"stat":"ok","monitors":[
              {"friendly_name":"OdontoSystem API","status":2,"custom_uptime_ratio":"100.000-99.861-99.952",
               "average_response_time":"412.5",
               "logs":[{"type":2,"datetime":1795742000,"duration":3600},
                       {"type":1,"datetime":1795738400,"duration":540,"reason":{"code":"503","detail":"Service Unavailable"}}]},
              {"friendly_name":"OdontoSystem Web","status":9,"custom_uptime_ratio":"98.500-99.700-99.900","logs":[]}
            ]}""";

    private final Clock reloj = Clock.fixed(Instant.parse("2026-11-26T22:00:00Z"), ZoneOffset.UTC);

    @Test
    @DisplayName("Lee estado, % en línea de 1/7/30 días, respuesta promedio y la última caída")
    void leeMonitores() {
        var monitores = ClienteUptimeRobot.leer(RESPUESTA);

        assertThat(monitores).hasSize(2);
        var api = monitores.get(0);
        assertThat(api.nombre()).isEqualTo("OdontoSystem API");
        assertThat(api.estado()).isEqualTo("ARRIBA");
        assertThat(api.disponibilidad24h()).isEqualTo(100.0);
        assertThat(api.disponibilidad7d()).isEqualTo(99.861);
        assertThat(api.disponibilidad30d()).isEqualTo(99.952);
        assertThat(api.respuestaPromedioMs()).isEqualTo(413);
        assertThat(api.ultimaCaida().inicio()).isEqualTo(Instant.ofEpochSecond(1795738400));
        assertThat(api.ultimaCaida().duracionSegundos()).isEqualTo(540);
        assertThat(api.ultimaCaida().motivo()).isEqualTo("Service Unavailable");

        var web = monitores.get(1);
        assertThat(web.estado()).isEqualTo("CAIDO");
        assertThat(web.respuestaPromedioMs()).isNull();
        assertThat(web.ultimaCaida()).isNull();
    }

    @Test
    @DisplayName("Sin UPTIMEROBOT_API_KEY no se llama a UptimeRobot")
    void sinLlave() {
        var cliente = new ClienteUptimeRobot("", RestClient.builder(), reloj);
        assertThat(cliente.consultar().estado()).isEqualTo("NO_CONFIGURADO");
    }

    @Test
    @DisplayName("Consulta una vez y reutiliza la respuesta durante 60 s")
    void cache() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.uptimerobot.com");
        MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();
        servidor.expect(requestTo("https://api.uptimerobot.com/v2/getMonitors"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(RESPUESTA, MediaType.APPLICATION_JSON));
        var cliente = new ClienteUptimeRobot("llave-de-solo-lectura", builder, reloj);

        assertThat(cliente.consultar().estado()).isEqualTo("OK");
        assertThat(cliente.consultar().monitores()).hasSize(2); // segunda vez: desde la caché, sin otra llamada
        servidor.verify();
    }

    @Test
    @DisplayName("Si UptimeRobot falla, el panel sigue y lo marca como no disponible")
    void falla() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.uptimerobot.com");
        MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();
        servidor.expect(requestTo("https://api.uptimerobot.com/v2/getMonitors")).andRespond(withServerError());
        var cliente = new ClienteUptimeRobot("llave-de-solo-lectura", builder, reloj);

        assertThat(cliente.consultar().estado()).isEqualTo("NO_DISPONIBLE");
    }

    @Test
    @DisplayName("Códigos de UptimeRobot: 2 arriba, 8/9 caído, 0 pausado y el resto sin datos")
    void codigos() {
        assertThat(ClienteUptimeRobot.estado(2)).isEqualTo("ARRIBA");
        assertThat(ClienteUptimeRobot.estado(8)).isEqualTo("CAIDO");
        assertThat(ClienteUptimeRobot.estado(9)).isEqualTo("CAIDO");
        assertThat(ClienteUptimeRobot.estado(0)).isEqualTo("PAUSADO");
        assertThat(ClienteUptimeRobot.estado(1)).isEqualTo("SIN_DATOS");
    }

    @Test
    @DisplayName("Respuesta con error o ilegible → se rechaza")
    void respuestaInvalida() {
        assertThatThrownBy(() -> ClienteUptimeRobot.leer("{\"stat\":\"fail\"}")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ClienteUptimeRobot.leer("no es json")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Porcentajes vacíos o raros quedan en blanco, sin romper el panel")
    void porcentajesRaros() {
        var monitores = ClienteUptimeRobot.leer("""
                {"stat":"ok","monitors":[{"friendly_name":"X","status":2,"custom_uptime_ratio":"abc--",
                 "logs":[{"type":1,"datetime":1795738400,"duration":60,"reason":{"code":"404"}}]}]}""");
        var m = monitores.get(0);
        assertThat(m.disponibilidad24h()).isNull();
        assertThat(m.disponibilidad7d()).isNull();
        assertThat(m.disponibilidad30d()).isNull();
        assertThat(m.ultimaCaida().motivo()).isEqualTo("404");
    }

    @Test
    @DisplayName("Si falla después de haber respondido, se muestran los últimos datos conocidos")
    void usaUltimosDatos() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.uptimerobot.com");
        MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();
        servidor.expect(requestTo("https://api.uptimerobot.com/v2/getMonitors"))
                .andRespond(withSuccess(RESPUESTA, MediaType.APPLICATION_JSON));
        servidor.expect(requestTo("https://api.uptimerobot.com/v2/getMonitors")).andRespond(withServerError());
        var reloj = new Instant[] {Instant.parse("2026-11-26T22:00:00Z")};
        Clock movil = new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId z) { return this; }
            @Override public Instant instant() { return reloj[0]; }
        };
        var cliente = new ClienteUptimeRobot("llave-de-solo-lectura", builder, movil);

        assertThat(cliente.consultar().estado()).isEqualTo("OK");
        reloj[0] = reloj[0].plusSeconds(120); // venció la caché: vuelve a consultar y falla
        assertThat(cliente.consultar().monitores()).hasSize(2);
        servidor.verify();
    }

    // --- Gráfica de 30 días y lista de caídas --------------------------------------------------

    @Test
    @DisplayName("Pide 30 rangos de un día en hora de Lima, del más antiguo a hoy")
    void rangosDeTreintaDias() {
        List<LocalDate> dias = ClienteUptimeRobot.ultimosDias(Instant.parse("2026-11-29T03:00:00Z")); // 28 nov en Lima
        assertThat(dias).hasSize(30);
        assertThat(dias.get(29)).isEqualTo(LocalDate.parse("2026-11-28"));
        assertThat(dias.get(0)).isEqualTo(LocalDate.parse("2026-10-30"));

        String rangos = ClienteUptimeRobot.rangos(List.of(LocalDate.parse("2026-11-28")));
        // 28 nov 00:00 en Lima = 05:00 UTC; termina un segundo antes del día siguiente.
        long inicio = Instant.parse("2026-11-28T05:00:00Z").getEpochSecond();
        assertThat(rangos).isEqualTo(inicio + "_" + (inicio + 86_399));
        assertThat(ClienteUptimeRobot.rangos(dias).split("-")).hasSize(30);
    }

    @Test
    @DisplayName("Une el % de cada día con su fecha; si no cuadran, no hay gráfica")
    void porDia() {
        var dias = List.of(LocalDate.parse("2026-11-27"), LocalDate.parse("2026-11-28"));

        var lista = ClienteUptimeRobot.porDia("100.000-99.375", dias);
        assertThat(lista).hasSize(2);
        assertThat(lista.get(0).fecha()).isEqualTo("2026-11-27T12:00-05:00");
        assertThat(lista.get(1).disponibilidad()).isEqualTo(99.375);

        assertThat(ClienteUptimeRobot.porDia("100.000", dias)).isEmpty();
        assertThat(ClienteUptimeRobot.porDia("", dias)).isEmpty();
        assertThat(ClienteUptimeRobot.porDia("100", List.of())).isEmpty();
    }

    @Test
    @DisplayName("Lee los % por día cuando la respuesta trae custom_uptime_ranges")
    void leeDias() {
        var dias = List.of(LocalDate.parse("2026-11-27"), LocalDate.parse("2026-11-28"));
        var monitores = ClienteUptimeRobot.leer("""
                {"stat":"ok","monitors":[{"friendly_name":"API","status":2,"custom_uptime_ratio":"100-100-100",
                  "custom_uptime_ranges":"99.400-100.000","logs":[]}]}""", dias);

        assertThat(monitores.get(0).dias()).extracting(ClienteUptimeRobot.Dia::disponibilidad)
                .containsExactly(99.4, 100.0);
        assertThat(monitores.get(0).caidas()).isEmpty();
    }

    @Test
    @DisplayName("Guarda las últimas 5 caídas, de la más reciente a la más antigua, sin los avisos de 'volvió'")
    void ultimasCaidas() throws Exception {
        StringBuilder logs = new StringBuilder("[");
        for (int i = 0; i < 7; i++) {
            logs.append(i == 0 ? "" : ",")
                    .append("{\"type\":2,\"datetime\":").append(2000 - i * 10).append(",\"duration\":60},")
                    .append("{\"type\":1,\"datetime\":").append(1999 - i * 10)
                    .append(",\"duration\":").append(60 + i).append(",\"reason\":{\"code\":\"503\"}}");
        }
        logs.append("]");

        var caidas = ClienteUptimeRobot.caidas(new ObjectMapper().readTree(logs.toString()));

        assertThat(caidas).hasSize(5);
        assertThat(caidas.get(0).inicio()).isEqualTo(Instant.ofEpochSecond(1999));
        assertThat(caidas.get(4).duracionSegundos()).isEqualTo(64);
        assertThat(caidas.get(0).motivo()).isEqualTo("503");
    }

    @Test
    @DisplayName("El monitor anterior (sin listas) arma la lista de caídas con la última")
    void constructorCompatible() {
        var c = new ClienteUptimeRobot.Caida(Instant.EPOCH, 60, "x");
        assertThat(new ClienteUptimeRobot.Monitor("API", "ARRIBA", 1.0, 1.0, 1.0, 1, c).caidas()).containsExactly(c);
        var sinCaida = new ClienteUptimeRobot.Monitor("API", "ARRIBA", 1.0, 1.0, 1.0, 1, null);
        assertThat(sinCaida.caidas()).isEqualTo(Collections.emptyList());
        assertThat(sinCaida.dias()).isEmpty();
    }
}
