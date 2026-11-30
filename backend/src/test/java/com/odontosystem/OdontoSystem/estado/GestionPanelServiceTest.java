package com.odontosystem.OdontoSystem.estado;

import com.odontosystem.OdontoSystem.estado.GestionPanelService.AvisoDatos;
import com.odontosystem.OdontoSystem.estado.GestionPanelService.Umbrales;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static com.odontosystem.OdontoSystem.estado.EstadoSistemaServiceTest.fila;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Gestión desde el panel: avisos (CRUD), notas de caídas, umbrales y mensajes revisados del chatbot. */
class GestionPanelServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final GestionPanelService servicio = new GestionPanelService(jdbc);

    private static AvisoDatos aviso() {
        return new AvisoDatos("  Mantenimiento  ", "Sin reservas de 2 a 3", "MANTENIMIENTO", true, true,
                "2026-11-30T02:00", "2026-11-30T03:00");
    }

    // --- Avisos ----------------------------------------------------------------------------------

    @Test
    @DisplayName("Crear: guarda en hora de Lima y devuelve el aviso con su id")
    void crear() {
        when(jdbc.queryForObject(eq(GestionPanelService.SQL_CREAR), eq(Long.class), any(Object[].class)))
                .thenReturn(7L);

        var a = servicio.crear(aviso());

        assertThat(a.id()).isEqualTo(7);
        assertThat(a.titulo()).isEqualTo("Mantenimiento");
        assertThat(a.desde()).isEqualTo("2026-11-30T02:00");
        verify(jdbc).queryForObject(GestionPanelService.SQL_CREAR, Long.class, "Mantenimiento", "Sin reservas de 2 a 3",
                "MANTENIMIENTO", true, true, Timestamp.from(Instant.parse("2026-11-30T07:00:00Z")),
                Timestamp.from(Instant.parse("2026-11-30T08:00:00Z")));
    }

    @Test
    @DisplayName("Editar y borrar: 404 si el aviso ya no existe")
    void editarYBorrar() {
        when(jdbc.update(eq(GestionPanelService.SQL_EDITAR), any(Object[].class))).thenReturn(1);
        assertThat(servicio.editar(3, aviso()).id()).isEqualTo(3);

        when(jdbc.update(eq(GestionPanelService.SQL_EDITAR), any(Object[].class))).thenReturn(0);
        assertThatThrownBy(() -> servicio.editar(3, aviso())).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("ya no existe");

        when(jdbc.update(GestionPanelService.SQL_BORRAR, 3L)).thenReturn(1);
        servicio.borrar(3);
        when(jdbc.update(GestionPanelService.SQL_BORRAR, 4L)).thenReturn(0);
        assertThatThrownBy(() -> servicio.borrar(4)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    @DisplayName("Valida título, mensaje, tipo, dónde mostrarlo y las fechas")
    void validaciones() {
        assertThatThrownBy(() -> GestionPanelService.validar(new AvisoDatos(" ", "m", "URGENTE", true, true,
                "2026-11-30T02:00", "2026-11-30T03:00"))).hasMessageContaining("título");
        assertThatThrownBy(() -> GestionPanelService.validar(new AvisoDatos("t", null, "URGENTE", true, true,
                "2026-11-30T02:00", "2026-11-30T03:00"))).hasMessageContaining("mensaje");
        assertThatThrownBy(() -> GestionPanelService.validar(new AvisoDatos("t", "m", "OTRO", true, true,
                "2026-11-30T02:00", "2026-11-30T03:00"))).hasMessageContaining("tipo");
        assertThatThrownBy(() -> GestionPanelService.validar(new AvisoDatos("t", "m", "URGENTE", false, false,
                "2026-11-30T02:00", "2026-11-30T03:00"))).hasMessageContaining("dónde");
        assertThatThrownBy(() -> GestionPanelService.validar(new AvisoDatos("t", "m", "URGENTE", true, false,
                "2026-11-30T03:00", "2026-11-30T03:00"))).hasMessageContaining("posterior");
        assertThatThrownBy(() -> GestionPanelService.validar(new AvisoDatos("t", "m", "URGENTE", true, false,
                null, "2026-11-30T03:00"))).hasMessageContaining("fechas");
        assertThatThrownBy(() -> GestionPanelService.validar(new AvisoDatos("t", "m", "URGENTE", true, false,
                "30/11/2026", "2026-11-30T03:00"))).hasMessageContaining("formato");
        assertThatThrownBy(() -> GestionPanelService.validar(new AvisoDatos("t".repeat(81), "m", "URGENTE", true,
                false, "2026-11-30T02:00", "2026-11-30T03:00"))).hasMessageContaining("80");
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("Lista los avisos con sus fechas en hora de Lima")
    void listar() {
        when(jdbc.queryForList(GestionPanelService.SQL_AVISOS)).thenReturn(List.of(fila("id", 1L, "titulo", "T",
                "mensaje", "M", "tipo", "URGENTE", "mostrar_web", true, "mostrar_app", false,
                "desde", Timestamp.from(Instant.parse("2026-11-30T07:00:00Z")),
                "hasta", Timestamp.from(Instant.parse("2026-11-30T08:30:00Z")))));

        var a = servicio.avisos().get(0);

        assertThat(a.web()).isTrue();
        assertThat(a.app()).isFalse();
        assertThat(a.desde()).isEqualTo("2026-11-30T02:00");
        assertThat(a.hasta()).isEqualTo("2026-11-30T03:30");
        assertThat(GestionPanelService.horaLocal(null)).isNull();
    }

    @Test
    @DisplayName("Avisos públicos vigentes según el canal")
    void activos() {
        when(jdbc.queryForList(GestionPanelService.SQL_ACTIVOS, true)).thenReturn(List.of(fila("id", 2L,
                "titulo", "T", "mensaje", "M", "tipo", "URGENTE", "hasta", Timestamp.from(Instant.EPOCH))));

        assertThat(servicio.activos(GestionPanelService.Canal.APP)).extracting(GestionPanelService.AvisoPublico::id)
                .containsExactly(2L);
        assertThat(servicio.activos(GestionPanelService.Canal.WEB)).isEmpty();
    }

    // --- Notas -----------------------------------------------------------------------------------

    @Test
    @DisplayName("Notas de caídas: guardar (crea o reemplaza), borrar y validar")
    void notas() {
        servicio.guardarNota(new GestionPanelService.Nota("OdontoSystem Web", "2026-11-26T21:37:00.500Z",
                "  Vercel reinició  "));
        verify(jdbc).update(GestionPanelService.SQL_GUARDAR_NOTA, "OdontoSystem Web",
                Timestamp.from(Instant.parse("2026-11-26T21:37:00Z")), "Vercel reinició");

        servicio.borrarNota("OdontoSystem Web", "2026-11-26T21:37:00Z");
        verify(jdbc).update(GestionPanelService.SQL_BORRAR_NOTA, "OdontoSystem Web",
                Timestamp.from(Instant.parse("2026-11-26T21:37:00Z")));

        assertThatThrownBy(() -> servicio.guardarNota(new GestionPanelService.Nota("W", "2026-11-26T21:37:00Z", " ")))
                .hasMessageContaining("nota");
        assertThatThrownBy(() -> servicio.guardarNota(new GestionPanelService.Nota(null, "2026-11-26T21:37:00Z", "x")))
                .hasMessageContaining("monitor");
        assertThatThrownBy(() -> servicio.borrarNota("W", "ayer")).hasMessageContaining("inicio");
        assertThatThrownBy(() -> servicio.borrarNota("W", null)).hasMessageContaining("inicio");
    }

    // --- Umbrales --------------------------------------------------------------------------------

    @Test
    @DisplayName("Umbrales: lee los guardados y completa lo que falte con los valores por defecto")
    void leerUmbrales() {
        when(jdbc.queryForList(GestionPanelService.SQL_UMBRALES)).thenReturn(List.of(
                fila("clave", "p95_alerta_ms", "valor", new java.math.BigDecimal("800.00")),
                fila("clave", "otra", "valor", "no es número")));

        assertThat(servicio.umbrales()).isEqualTo(new Umbrales(800, 2000, 1, 5));
    }

    @Test
    @DisplayName("Umbrales: sin base de datos se usan los valores por defecto")
    void umbralesSinBase() {
        when(jdbc.queryForList(GestionPanelService.SQL_UMBRALES)).thenThrow(new IllegalStateException("caída"));
        assertThat(servicio.umbrales()).isEqualTo(GestionPanelService.UMBRALES_POR_DEFECTO);
        assertThat(GestionPanelService.leerUmbrales(null)).isEqualTo(GestionPanelService.UMBRALES_POR_DEFECTO);
    }

    @Test
    @DisplayName("Umbrales: guarda los cuatro y rechaza valores sin sentido")
    void guardarUmbrales() {
        var u = new Umbrales(1200, 2500, 2, 6);
        assertThat(servicio.guardarUmbrales(u)).isEqualTo(u);
        verify(jdbc).update(GestionPanelService.SQL_GUARDAR_UMBRAL, "p95_critico_ms", 2500.0);

        assertThatThrownBy(() -> servicio.guardarUmbrales(new Umbrales(50, 2000, 1, 5))).hasMessageContaining("bajos");
        assertThatThrownBy(() -> servicio.guardarUmbrales(new Umbrales(2000, 1000, 1, 5))).hasMessageContaining("mayor");
        assertThatThrownBy(() -> servicio.guardarUmbrales(new Umbrales(1000, 2000, 5, 5))).hasMessageContaining("mayor");
        assertThatThrownBy(() -> servicio.guardarUmbrales(new Umbrales(1000, 90_000, 1, 5))).hasMessageContaining("altos");
        assertThatThrownBy(() -> servicio.guardarUmbrales(new Umbrales(1000, 2000, 1, 150))).hasMessageContaining("altos");
    }

    // --- Chatbot ---------------------------------------------------------------------------------

    @Test
    @DisplayName("Marcar y desmarcar un mensaje del chatbot como revisado")
    void revisados() {
        servicio.marcarRevisado(new GestionPanelService.Revision("¿aceptan yape?", true));
        verify(jdbc).update(GestionPanelService.SQL_REVISADO, "¿aceptan yape?");
        servicio.marcarRevisado(new GestionPanelService.Revision("¿aceptan yape?", false));
        verify(jdbc).update(GestionPanelService.SQL_NO_REVISADO, "¿aceptan yape?");
        assertThatThrownBy(() -> servicio.marcarRevisado(new GestionPanelService.Revision(" ", true)))
                .hasMessageContaining("mensaje");
        verify(jdbc, never()).update(eq(GestionPanelService.SQL_BORRAR), anyLong());
    }
}
