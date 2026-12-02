package com.odontosystem.OdontoSystem.citas;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Tarea que cierra las propuestas de cambio de horario que no se respondieron a tiempo. */
class TareasCitasTest {

    private final CitaService citaService = mock(CitaService.class);
    private final PropuestaReprogramacionService propuestas = mock(PropuestaReprogramacionService.class);
    private final TareasCitas tareas = new TareasCitas(citaService, propuestas);

    @Test
    @DisplayName("Procesa cada propuesta vencida por separado: si una falla, las demás siguen")
    void vencePropuestas() {
        UUID cancelada = UUID.randomUUID();
        UUID anulada = UUID.randomUUID();
        UUID conError = UUID.randomUUID();
        when(propuestas.vencidas()).thenReturn(List.of(conError, cancelada, anulada));
        when(propuestas.vencer(conError)).thenThrow(new IllegalStateException("BD ocupada"));
        when(propuestas.vencer(cancelada)).thenReturn(true);
        when(propuestas.vencer(anulada)).thenReturn(false);

        assertThatCode(tareas::vencerPropuestas).doesNotThrowAnyException();

        verify(propuestas).vencer(cancelada);
        verify(propuestas).vencer(anulada);
    }

    @Test
    @DisplayName("Sin propuestas vencidas no hace nada")
    void sinVencidas() {
        when(propuestas.vencidas()).thenReturn(List.of());

        assertThatCode(tareas::vencerPropuestas).doesNotThrowAnyException();
    }
}
