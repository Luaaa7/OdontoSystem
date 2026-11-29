package com.odontosystem.OdontoSystem.estado;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Rutas de gestión del panel y avisos públicos: códigos de respuesta y caché. */
class GestionPanelControllerTest {

    private final GestionPanelService gestion = mock(GestionPanelService.class);
    private final GestionPanelController controlador = new GestionPanelController(gestion);

    private static final GestionPanelService.AvisoDatos DATOS = new GestionPanelService.AvisoDatos("t", "m",
            "URGENTE", true, true, "2026-11-30T02:00", "2026-11-30T03:00");
    private static final GestionPanelService.Aviso AVISO = new GestionPanelService.Aviso(1, "t", "m", "URGENTE",
            true, true, "2026-11-30T02:00", "2026-11-30T03:00");

    @Test
    @DisplayName("Avisos: listar sin caché, crear 201, editar 200 y borrar 204")
    void avisos() {
        when(gestion.avisos()).thenReturn(List.of(AVISO));
        when(gestion.crear(DATOS)).thenReturn(AVISO);
        when(gestion.editar(1, DATOS)).thenReturn(AVISO);

        var lista = controlador.avisos();
        assertThat(lista.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(lista.getBody()).containsExactly(AVISO);
        assertThat(controlador.crear(DATOS).getStatusCode().value()).isEqualTo(201);
        assertThat(controlador.editar(1, DATOS)).isEqualTo(AVISO);
        assertThat(controlador.borrar(1).getStatusCode().value()).isEqualTo(204);
        verify(gestion).borrar(1);
    }

    @Test
    @DisplayName("Notas, umbrales y revisados")
    void resto() {
        var nota = new GestionPanelService.Nota("API", "2026-11-26T21:37:00Z", "x");
        assertThat(controlador.guardarNota(nota).getStatusCode().value()).isEqualTo(204);
        verify(gestion).guardarNota(nota);
        assertThat(controlador.borrarNota("API", "2026-11-26T21:37:00Z").getStatusCode().value()).isEqualTo(204);
        verify(gestion).borrarNota("API", "2026-11-26T21:37:00Z");

        when(gestion.umbrales()).thenReturn(GestionPanelService.UMBRALES_POR_DEFECTO);
        assertThat(controlador.umbrales()).isEqualTo(GestionPanelService.UMBRALES_POR_DEFECTO);
        when(gestion.guardarUmbrales(GestionPanelService.UMBRALES_POR_DEFECTO))
                .thenReturn(GestionPanelService.UMBRALES_POR_DEFECTO);
        assertThat(controlador.guardarUmbrales(GestionPanelService.UMBRALES_POR_DEFECTO))
                .isEqualTo(GestionPanelService.UMBRALES_POR_DEFECTO);

        var r = new GestionPanelService.Revision("hola", true);
        assertThat(controlador.marcarRevisado(r).getStatusCode().value()).isEqualTo(204);
        verify(gestion).marcarRevisado(r);
    }

    @Test
    @DisplayName("Avisos públicos: canal app o web (por defecto) y un minuto de caché")
    void publicos() {
        var publico = new AvisosPublicosController(gestion);
        when(gestion.activos(GestionPanelService.Canal.APP)).thenReturn(List.of());
        when(gestion.activos(GestionPanelService.Canal.WEB)).thenReturn(List.of());

        var app = publico.activos("APP");
        assertThat(app.getHeaders().getCacheControl()).isEqualTo("max-age=60, public");
        verify(gestion).activos(GestionPanelService.Canal.APP);
        publico.activos("web");
        verify(gestion).activos(GestionPanelService.Canal.WEB);
    }
}
