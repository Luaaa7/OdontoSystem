package com.odontosystem.OdontoSystem.notificaciones;

import org.springframework.http.client.SimpleClientHttpRequestFactory;

import java.time.Duration;

/**
 * Límites de tiempo para las llamadas HTTP de correo (Brevo) y push (Firebase).
 * Sin ellos, un servicio que deja la conexión abierta sin responder deja el hilo esperando para siempre; y como las
 * tareas programadas (recordatorios) envían avisos, eso congelaba a las demás tareas. Mismos valores que Factiliza.
 */
final class TiemposHttp {

    static final Duration CONEXION = Duration.ofSeconds(5);
    static final Duration LECTURA = Duration.ofSeconds(15);

    private TiemposHttp() {
    }

    static SimpleClientHttpRequestFactory fabrica() {
        return fabrica(CONEXION, LECTURA);
    }

    static SimpleClientHttpRequestFactory fabrica(Duration conexion, Duration lectura) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(conexion);
        f.setReadTimeout(lectura);
        return f;
    }
}
