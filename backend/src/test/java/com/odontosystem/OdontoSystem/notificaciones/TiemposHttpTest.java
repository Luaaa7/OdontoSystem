package com.odontosystem.OdontoSystem.notificaciones;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** Correo y push no pueden quedarse esperando para siempre: congelarían las tareas programadas. */
class TiemposHttpTest {

    @Test
    @DisplayName("Un servicio que acepta la conexión pero nunca responde falla a tiempo, no se queda esperando")
    void servicioMudoFallaATiempo() throws Exception {
        try (ServerSocket mudo = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread aceptar = Thread.ofVirtual().start(() -> {
                try (Socket s = mudo.accept()) {
                    // acepta y no contesta nada: solo lee hasta que el cliente se rinde y cierra
                    s.getInputStream().readAllBytes();
                } catch (java.io.IOException ignorada) {
                    // el cliente cerró la conexión al vencer su tiempo
                }
            });
            RestClient cliente = RestClient.builder()
                    .requestFactory(TiemposHttp.fabrica(Duration.ofSeconds(1), Duration.ofMillis(300)))
                    .baseUrl("http://127.0.0.1:" + mudo.getLocalPort())
                    .build();

            assertTimeoutPreemptively(Duration.ofSeconds(3), () ->
                    assertThatThrownBy(() -> cliente.get().uri("/").retrieve().toBodilessEntity())
                            .isInstanceOf(ResourceAccessException.class));
            aceptar.interrupt();
        }
    }

    @Test
    @DisplayName("Los límites son 5 s para conectar y 15 s para leer (como Factiliza)")
    void limites() {
        assertThat(TiemposHttp.CONEXION).isEqualTo(Duration.ofSeconds(5));
        assertThat(TiemposHttp.LECTURA).isEqualTo(Duration.ofSeconds(15));
        assertThat(TiemposHttp.fabrica()).isNotNull();
    }

    @Test
    @DisplayName("Las tareas programadas tienen más de 1 hilo: una lenta no frena a las demás")
    void variosHilosParaLasTareas() throws Exception {
        Properties props = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            props.load(in);
        }
        assertThat(Integer.parseInt(props.getProperty("spring.task.scheduling.pool.size"))).isGreaterThan(1);
    }

    @Test
    @DisplayName("Brevo: arranca con llave y remitente; sin ellos avisa al iniciar")
    void brevo() {
        assertThat(new EnviadorBrevo("llave-de-prueba", "avisos@odontosystem.pe", "OdontoSystem").activo()).isTrue();
        assertThatThrownBy(() -> new EnviadorBrevo("", "avisos@odontosystem.pe", "OdontoSystem"))
                .isInstanceOf(IllegalStateException.class);
    }
}
