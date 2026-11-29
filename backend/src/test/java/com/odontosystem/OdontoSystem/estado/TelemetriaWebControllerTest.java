package com.odontosystem.OdontoSystem.estado;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** POST /api/public/telemetria: 204 si se guarda, 429 si la IP se pasó del límite. */
class TelemetriaWebControllerTest {

    private final TelemetriaWebService servicio = mock(TelemetriaWebService.class);
    private final LimiteTelemetria limite = mock(LimiteTelemetria.class);
    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final TelemetriaWebController controlador = new TelemetriaWebController(servicio, limite);

    @Test
    @DisplayName("Dentro del límite: guarda y responde 204")
    void guarda() {
        when(request.getRemoteAddr()).thenReturn("1.1.1.1");
        when(limite.permitir("1.1.1.1")).thenReturn(true);

        assertThat(controlador.registrar("{}", "UA", request).getStatusCode().value()).isEqualTo(204);
        verify(servicio).registrar("{}", "UA");
    }

    @Test
    @DisplayName("Fuera del límite: 429 y no guarda nada")
    void limite() {
        when(request.getRemoteAddr()).thenReturn("1.1.1.1");
        when(limite.permitir("1.1.1.1")).thenReturn(false);

        assertThat(controlador.registrar("{}", "UA", request).getStatusCode().value()).isEqualTo(429);
        verify(servicio, never()).registrar(anyString(), anyString());
    }
}
