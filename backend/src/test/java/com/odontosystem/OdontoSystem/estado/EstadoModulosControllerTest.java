package com.odontosystem.OdontoSystem.estado;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Secciones del panel: responden 200 sin caché y el reintento devuelve 204. */
class EstadoModulosControllerTest {

    private final EstadoCopService cop = mock(EstadoCopService.class);
    private final EstadoChatbotService chatbot = mock(EstadoChatbotService.class);
    private final EstadoModulosController controlador = new EstadoModulosController(cop, chatbot);

    @Test
    @DisplayName("GET /api/estado/cop y /api/estado/chatbot: 200 y no-store")
    void secciones() {
        when(cop.obtener()).thenReturn(new EstadoCopService.EstadoCop(7, 0, 0, null, 0, null, List.of(),
                new EstadoCopService.Salud(true, true, null, 0, null), List.of()));
        when(chatbot.obtener()).thenReturn(new EstadoChatbotService.EstadoChatbot(7, 0, 0, 0, 0, List.of(), List.of(),
                new EstadoChatbotService.Embudo(0, 0, 0, 0), List.of()));

        var a = controlador.cop();
        var b = controlador.chatbot();

        assertThat(a.getStatusCode().value()).isEqualTo(200);
        assertThat(a.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(a.getBody()).isNotNull();
        assertThat(b.getStatusCode().value()).isEqualTo(200);
        assertThat(b.getBody()).isNotNull();
    }

    @Test
    @DisplayName("POST /api/estado/cop/{id}/reintentar: 204")
    void reintentar() {
        UUID id = UUID.randomUUID();
        assertThat(controlador.reintentarCop(id).getStatusCode().value()).isEqualTo(204);
        verify(cop).reintentar(id);
    }
}
