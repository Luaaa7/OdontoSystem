package com.odontosystem.OdontoSystem.estado;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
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
}
