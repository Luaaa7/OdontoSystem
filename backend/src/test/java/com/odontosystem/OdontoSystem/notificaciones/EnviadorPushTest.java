package com.odontosystem.OdontoSystem.notificaciones;

import com.odontosystem.OdontoSystem.notificaciones.EnviadorPush.Resultado;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Envío a Firebase (FCM v1) contra un servidor simulado, con una cuenta de servicio de prueba. */
class EnviadorPushTest {

    private static final Clock RELOJ = Clock.fixed(Instant.parse("2026-10-20T15:00:00Z"), ZoneOffset.UTC);

    private static String cuentaDePrueba() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair par = g.generateKeyPair();
        String pem = "-----BEGIN PRIVATE KEY-----\\n"
                + Base64.getEncoder().encodeToString(par.getPrivate().getEncoded()) + "\\n-----END PRIVATE KEY-----\\n";
        return "{\"type\":\"service_account\",\"project_id\":\"odontosystem-test\","
                + "\"client_email\":\"push@odontosystem-test.iam.gserviceaccount.com\","
                + "\"token_uri\":\"https://oauth2.googleapis.com/token\",\"private_key\":\"" + pem + "\"}";
    }

    @Test
    @DisplayName("Sin credenciales queda apagado")
    void apagado() {
        assertThat(new EnviadorPush("", RELOJ).activo()).isFalse();
        assertThat(new EnviadorPush("no es json", RELOJ).activo()).isFalse();
    }

    @Test
    @DisplayName("Pide el token de acceso a Google una vez y envía a FCM v1 con título, cuerpo y datos")
    void envia() throws Exception {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();
        EnviadorPush push = new EnviadorPush(cuentaDePrueba(), RELOJ, builder);
        assertThat(push.activo()).isTrue();

        servidor.expect(requestTo("https://oauth2.googleapis.com/token")).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"ya29.prueba\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));
        for (int i = 0; i < 2; i++) {
            servidor.expect(requestTo("https://fcm.googleapis.com/v1/projects/odontosystem-test/messages:send"))
                    .andExpect(header("Authorization", "Bearer ya29.prueba"))
                    .andExpect(jsonPath("$.message.token").value("tok-1"))
                    .andExpect(jsonPath("$.message.notification.title").value("Recordatorio"))
                    .andExpect(jsonPath("$.message.data.tipo").value("RECORDATORIO_CITA"))
                    .andRespond(withSuccess("{\"name\":\"projects/x/messages/1\"}", MediaType.APPLICATION_JSON));
        }

        assertThat(push.enviar("tok-1", "Recordatorio", "Tu cita es mañana", Map.of("tipo", "RECORDATORIO_CITA")))
                .isEqualTo(Resultado.ENVIADO);
        assertThat(push.enviar("tok-1", "Recordatorio", "Tu cita es mañana", Map.of("tipo", "RECORDATORIO_CITA")))
                .isEqualTo(Resultado.ENVIADO); // reutiliza el token de acceso
        servidor.verify();
    }

    @Test
    @DisplayName("El JWT que se manda a Google lleva el destinatario (aud) como texto, no como lista")
    void audienciaComoTexto() throws Exception {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();
        EnviadorPush push = new EnviadorPush(cuentaDePrueba(), RELOJ, builder);
        AtomicReference<String> contenido = new AtomicReference<>();

        servidor.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andExpect(peticion -> contenido.set(contenidoDelJwt(((MockClientHttpRequest) peticion).getBodyAsString())))
                .andRespond(withSuccess("{\"access_token\":\"ya29.prueba\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));
        servidor.expect(requestTo("https://fcm.googleapis.com/v1/projects/odontosystem-test/messages:send"))
                .andRespond(withSuccess("{\"name\":\"projects/x/messages/1\"}", MediaType.APPLICATION_JSON));

        assertThat(push.enviar("tok-1", "T", "C", Map.of())).isEqualTo(Resultado.ENVIADO);
        assertThat(contenido.get()).contains("\"aud\":\"https://oauth2.googleapis.com/token\"");
    }

    @Test
    @DisplayName("Si Google niega el permiso, no se intenta el envío a Firebase y el resultado es FALLIDO")
    void permisoRechazado() throws Exception {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();
        EnviadorPush push = new EnviadorPush(cuentaDePrueba(), RELOJ, builder);

        servidor.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"invalid_grant\",\"error_description\":\"Invalid JWT\"}"));

        assertThat(push.enviar("tok-1", "T", "C", Map.of())).isEqualTo(Resultado.FALLIDO);
        servidor.verify(); // solo se llamó al permiso, nunca a messages:send
    }

    @Test
    @DisplayName("Si no se puede pedir el permiso (sin red), tampoco se intenta el envío: FALLIDO")
    void permisoSinRed() throws Exception {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();
        EnviadorPush push = new EnviadorPush(cuentaDePrueba(), RELOJ, builder);

        servidor.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withException(new SocketTimeoutException("sin red")));

        assertThat(push.enviar("tok-1", "T", "C", Map.of())).isEqualTo(Resultado.FALLIDO);
        servidor.verify();
    }

    /** Parte central (claims) del JWT que va en el campo assertion del formulario. */
    private static String contenidoDelJwt(String formulario) {
        for (String campo : formulario.split("&")) {
            if (campo.startsWith("assertion=")) {
                String jwt = URLDecoder.decode(campo.substring("assertion=".length()), StandardCharsets.UTF_8);
                return new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]), StandardCharsets.UTF_8);
            }
        }
        return "";
    }

    @Test
    @DisplayName("Token de celular que ya no existe (404 UNREGISTERED) → INVALIDO")
    void tokenInvalido() throws Exception {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();
        EnviadorPush push = new EnviadorPush(cuentaDePrueba(), RELOJ, builder);

        servidor.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withSuccess("{\"access_token\":\"ya29.prueba\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));
        servidor.expect(requestTo("https://fcm.googleapis.com/v1/projects/odontosystem-test/messages:send"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":{\"status\":\"NOT_FOUND\",\"details\":[{\"errorCode\":\"UNREGISTERED\"}]}}"));

        assertThat(push.enviar("tok-viejo", "T", "C", Map.of())).isEqualTo(Resultado.INVALIDO);
    }

    @Test
    void elErrorDeFirebaseSeEscribeEnUnaSolaLinea() {
        String cuerpo = "{\n  \"error\": {\n    \"code\": 400,\n    \"status\": \"INVALID_ARGUMENT\"\n  }\n}";

        assertThat(EnviadorPush.enUnaLinea(cuerpo))
                .isEqualTo("{ \"error\": { \"code\": 400, \"status\": \"INVALID_ARGUMENT\" } }");
        assertThat(EnviadorPush.enUnaLinea(null)).isEmpty();
        assertThat(EnviadorPush.enUnaLinea("x".repeat(5000))).hasSize(1001);
    }
}
