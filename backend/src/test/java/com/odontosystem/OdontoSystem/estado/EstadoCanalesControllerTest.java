package com.odontosystem.OdontoSystem.estado;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** GET /api/estado/web y /api/estado/notificaciones: 200 sin caché. */
class EstadoCanalesControllerTest {

    private final EstadoWebService web = mock(EstadoWebService.class);
    private final EstadoNotificacionesService notificaciones = mock(EstadoNotificacionesService.class);
    private final EstadoCanalesController controlador = new EstadoCanalesController(web, notificaciones);

    @Test
    @DisplayName("Las dos secciones responden 200 con no-store")
    void secciones() {
        when(web.obtener()).thenReturn(new EstadoWebService.EstadoWeb(null, List.of(), List.of(), List.of()));
        when(notificaciones.obtener()).thenReturn(new EstadoNotificacionesService.EstadoNotificaciones(7, 0, 0, 0, 0,
                List.of(), List.of(), null));

        var a = controlador.web();
        var b = controlador.notificaciones();

        assertThat(a.getStatusCode().value()).isEqualTo(200);
        assertThat(a.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(a.getBody()).isNotNull();
        assertThat(b.getStatusCode().value()).isEqualTo(200);
        assertThat(b.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(b.getBody()).isNotNull();
    }
}
