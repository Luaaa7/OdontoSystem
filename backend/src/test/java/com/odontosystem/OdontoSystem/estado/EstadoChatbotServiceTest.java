package com.odontosystem.OdontoSystem.estado;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static com.odontosystem.OdontoSystem.estado.EstadoSistemaServiceTest.fila;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Panel de estado, sección chatbot: conversaciones, intenciones, embudo y mensajes no entendidos. */
class EstadoChatbotServiceTest {

    private final Clock reloj = Clock.fixed(Instant.parse("2026-11-28T20:00:00Z"), ZoneOffset.UTC);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final EstadoChatbotService servicio = new EstadoChatbotService(jdbc, reloj);

    @Test
    @DisplayName("Resume la semana: conversaciones por canal, intenciones, embudo y lo que no entendió")
    void resumen() {
        when(jdbc.queryForList(EstadoChatbotService.SQL_POR_DIA)).thenReturn(List.of(
                fila("dia", "2026-11-28", "canal", "WEB", "total", 3L),
                fila("dia", "2026-11-28", "canal", "MOVIL", "total", 2L),
                fila("dia", "2026-11-23", "canal", "WEB", "total", 4L),
                fila("dia", "2026-10-01", "canal", "WEB", "total", 1L)));
        when(jdbc.queryForList(EstadoChatbotService.SQL_INTENCIONES)).thenReturn(List.of(
                fila("intencion", "BUSCAR_ODONTOLOGO", "total", 10L),
                fila("intencion", "DESCONOCIDA", "total", 2L)));
        when(jdbc.queryForList(EstadoChatbotService.SQL_EMBUDO)).thenReturn(List.of(
                fila("abrieron", 10L, "buscaron", 7L, "pidieron", 5L, "reservaron", 3L)));
        when(jdbc.queryForList(EstadoChatbotService.SQL_NO_ENTENDIDOS)).thenReturn(List.of(
                fila("texto", "¿aceptan yape?", "veces", 5L),
                fila("texto", "mi dni es 12345678", "veces", 1L),
                fila("texto", "mi dni es 87654321", "veces", 1L)));

        when(jdbc.queryForList(EstadoChatbotService.SQL_REVISADOS, String.class)).thenReturn(List.of("¿aceptan yape?"));

        var e = servicio.obtener();

        assertThat(e.ventanaDias()).isEqualTo(7);
        assertThat(e.web()).isEqualTo(8);
        assertThat(e.movil()).isEqualTo(2);
        assertThat(e.conversaciones()).isEqualTo(10);
        assertThat(e.porDia()).hasSize(7);
        assertThat(e.porDia().get(6).web()).isEqualTo(3);
        assertThat(e.porDia().get(6).movil()).isEqualTo(2);
        assertThat(e.porDia().get(1).web()).isEqualTo(4);
        assertThat(e.mensajes()).isEqualTo(12);
        assertThat(e.intenciones()).hasSize(2);
        assertThat(e.embudo()).isEqualTo(new EstadoChatbotService.Embudo(10, 7, 5, 3));
        // Los dos mensajes con DNI se agrupan en uno solo, sin el número
        assertThat(e.noEntendidos()).extracting(EstadoChatbotService.NoEntendido::texto)
                .containsExactly("¿aceptan yape?", "mi dni es [número]");
        assertThat(e.noEntendidos().get(1).veces()).isEqualTo(2);
        assertThat(e.noEntendidos().get(0).revisado()).isTrue();
        assertThat(e.noEntendidos().get(1).revisado()).isFalse();
    }

    @Test
    @DisplayName("Sin conversaciones: todo en cero, siete días vacíos")
    void vacio() {
        var e = servicio.obtener();
        assertThat(e.conversaciones()).isZero();
        assertThat(e.porDia()).hasSize(7).allMatch(d -> d.web() == 0 && d.movil() == 0);
        assertThat(e.embudo()).isEqualTo(new EstadoChatbotService.Embudo(0, 0, 0, 0));
        assertThat(e.noEntendidos()).isEmpty();
    }

    @Test
    @DisplayName("Quita correos y números largos de los mensajes")
    void sinDatosPersonales() {
        assertThat(EstadoChatbotService.sinDatosPersonales("escríbanme a ana.p@gmail.com"))
                .isEqualTo("escríbanme a [correo]");
        assertThat(EstadoChatbotService.sinDatosPersonales("mi cel 987 654 321")).isEqualTo("mi cel [número]");
        assertThat(EstadoChatbotService.sinDatosPersonales("a las 10")).isEqualTo("a las 10");
    }
}
