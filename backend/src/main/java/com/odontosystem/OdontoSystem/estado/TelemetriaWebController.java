package com.odontosystem.OdontoSystem.estado;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * La web manda aquí, sin sesión, la velocidad que midió y los errores de JavaScript que vio el usuario.
 * <p>{@code POST /api/public/telemetria} con un JSON (ver {@link TelemetriaWebService}).</p>
 * Acepta {@code text/plain} porque así lo envía {@code navigator.sendBeacon} sin pedir permiso CORS antes.
 * Responde 204 si lo guardó, 400 si no sirve y 429 si esa IP ya mandó demasiados en el último minuto.
 */
@RestController
public class TelemetriaWebController {

    private final TelemetriaWebService telemetria;
    private final LimiteTelemetria limite;

    public TelemetriaWebController(TelemetriaWebService telemetria, LimiteTelemetria limite) {
        this.telemetria = telemetria;
        this.limite = limite;
    }

    @PostMapping(value = "/api/public/telemetria",
            consumes = {MediaType.TEXT_PLAIN_VALUE, MediaType.APPLICATION_JSON_VALUE})
    public ResponseEntity<Void> registrar(@RequestBody String cuerpo,
                                          @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent,
                                          HttpServletRequest request) {
        if (!limite.permitir(request.getRemoteAddr())) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        telemetria.registrar(cuerpo, userAgent);
        return ResponseEntity.noContent().build();
    }
}
