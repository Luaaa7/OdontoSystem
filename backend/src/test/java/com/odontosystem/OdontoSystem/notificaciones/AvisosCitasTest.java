package com.odontosystem.OdontoSystem.notificaciones;

import com.odontosystem.OdontoSystem.citas.PropuestaReprogramacionCreada;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** El aviso de una propuesta de cambio sale por NotificacionService y un fallo no rompe nada. */
class AvisosCitasTest {

    private final NotificacionService notificaciones = mock(NotificacionService.class);
    private final AvisosCitas avisos = new AvisosCitas(notificaciones);
    private final PropuestaReprogramacionCreada evento = new PropuestaReprogramacionCreada(UUID.randomUUID(),
            List.of(OffsetDateTime.parse("2026-12-10T10:00-05:00")), "Emergencia",
            OffsetDateTime.parse("2026-12-09T08:00-05:00"));

    @Test
    @DisplayName("Avisa al paciente de la propuesta")
    void avisa() {
        avisos.alProponerCambio(evento);

        verify(notificaciones).avisarPropuestaDeCambio(evento);
    }

    @Test
    @DisplayName("Si el aviso falla, no se propaga el error")
    void fallaSinRomper() {
        doThrow(new IllegalStateException("SMTP caído")).when(notificaciones).avisarPropuestaDeCambio(any());

        assertThatCode(() -> avisos.alProponerCambio(evento)).doesNotThrowAnyException();
    }
}
