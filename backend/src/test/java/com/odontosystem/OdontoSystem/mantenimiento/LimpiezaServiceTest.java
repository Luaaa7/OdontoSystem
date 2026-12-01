package com.odontosystem.OdontoSystem.mantenimiento;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Limpieza diaria de tokens y códigos vencidos. */
class LimpiezaServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    @Test
    @DisplayName("Borra tokens y códigos con los plazos configurados y devuelve cuántos borró")
    void limpia() {
        when(jdbc.update(LimpiezaService.SQL_TOKENS, 30, 30)).thenReturn(12);
        when(jdbc.update(LimpiezaService.SQL_CODIGOS, 7)).thenReturn(3);

        var resultado = new LimpiezaService(jdbc, 30, 7).limpiar();

        assertThat(resultado).isEqualTo(new LimpiezaService.Resultado(12, 3));
    }

    @Test
    @DisplayName("Un plazo de 0 o negativo se toma como 1 día: nunca borra lo que aún no venció")
    void plazoMinimo() {
        new LimpiezaService(jdbc, 0, -5).limpiar();

        verify(jdbc).update(LimpiezaService.SQL_TOKENS, 1, 1);
        verify(jdbc).update(LimpiezaService.SQL_CODIGOS, 1);
    }
}
