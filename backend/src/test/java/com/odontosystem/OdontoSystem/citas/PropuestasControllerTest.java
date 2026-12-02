package com.odontosystem.OdontoSystem.citas;

import com.odontosystem.OdontoSystem.citas.CitaDtos.CitaResponse;
import com.odontosystem.OdontoSystem.citas.PropuestaDtos.AceptarPropuestaRequest;
import com.odontosystem.OdontoSystem.citas.PropuestaDtos.PropuestaRequest;
import com.odontosystem.OdontoSystem.citas.PropuestaDtos.PropuestaResponse;
import com.odontosystem.OdontoSystem.entity.RolUsuario;
import com.odontosystem.OdontoSystem.entity.Usuario;
import com.odontosystem.OdontoSystem.security.UsuarioPrincipal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Los endpoints de propuestas pasan el usuario de la sesión al servicio y devuelven lo que este responde. */
class PropuestasControllerTest {

    private final PropuestaReprogramacionService servicio = mock(PropuestaReprogramacionService.class);
    private final PropuestasController controlador = new PropuestasController(servicio);

    private static UsuarioPrincipal sesion(UUID id, RolUsuario rol) {
        return new UsuarioPrincipal(Usuario.builder().id(id).correo("prueba@odontosystem.test").rol(rol).build());
    }

    @Test
    @DisplayName("El odontólogo propone y ve sus propuestas pendientes")
    void odontologo() {
        UUID odontologo = UUID.randomUUID();
        UUID cita = UUID.randomUUID();
        PropuestaRequest pedido = new PropuestaRequest(List.of(OffsetDateTime.parse("2026-12-10T10:00-05:00")), "Emergencia");
        PropuestaResponse respuesta = mock(PropuestaResponse.class);
        when(servicio.proponer(odontologo, cita, pedido)).thenReturn(respuesta);
        when(servicio.pendientesDelOdontologo(odontologo)).thenReturn(List.of(respuesta));

        UsuarioPrincipal yo = sesion(odontologo, RolUsuario.ODONTOLOGO);
        assertThat(controlador.proponer(yo, cita, pedido)).isSameAs(respuesta);
        assertThat(controlador.pendientesDelOdontologo(yo)).containsExactly(respuesta);
    }

    @Test
    @DisplayName("El paciente ve, acepta o rechaza las propuestas de sus citas")
    void paciente() {
        UUID paciente = UUID.randomUUID();
        UUID cita = UUID.randomUUID();
        OffsetDateTime inicio = OffsetDateTime.parse("2026-12-10T10:00-05:00");
        PropuestaResponse propuesta = mock(PropuestaResponse.class);
        CitaResponse movida = mock(CitaResponse.class);
        CitaResponse cancelada = mock(CitaResponse.class);
        when(servicio.pendientesDelPaciente(paciente)).thenReturn(List.of(propuesta));
        when(servicio.aceptar(paciente, cita, inicio)).thenReturn(movida);
        when(servicio.rechazar(paciente, cita)).thenReturn(cancelada);

        UsuarioPrincipal yo = sesion(paciente, RolUsuario.PACIENTE);
        assertThat(controlador.pendientesDelPaciente(yo)).containsExactly(propuesta);
        assertThat(controlador.aceptar(yo, cita, new AceptarPropuestaRequest(inicio))).isSameAs(movida);
        assertThat(controlador.rechazar(yo, cita)).isSameAs(cancelada);
    }
}
