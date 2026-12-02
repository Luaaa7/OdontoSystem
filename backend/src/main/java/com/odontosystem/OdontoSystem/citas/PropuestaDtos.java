package com.odontosystem.OdontoSystem.citas;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Propuesta de cambio de horario (JSON en snake_case). */
public final class PropuestaDtos {

    private PropuestaDtos() {
    }

    /** horarios: de 1 a 3 inicios exactos de turnos libres (de /disponibilidad, mismo servicio). */
    public record PropuestaRequest(@NotNull @Size(min = 1, max = 3) List<@NotNull OffsetDateTime> horarios,
                                   @Size(max = 500) String mensaje) {}

    /** inicio: uno de los horarios propuestos u otro turno libre que elija el paciente. */
    public record AceptarPropuestaRequest(@NotNull OffsetDateTime inicio) {}

    /**
     * Trae lo necesario para mostrar la tarjeta sin otra llamada; odontologo_id y servicio_id sirven para pedir
     * /api/odontologos/{odontologo_id}/disponibilidad si el paciente quiere elegir otro día.
     */
    public record PropuestaResponse(UUID id,
                                    UUID citaId,
                                    String estado,
                                    List<OffsetDateTime> horarios,
                                    String mensaje,
                                    OffsetDateTime venceEn,
                                    OffsetDateTime creadoEn,
                                    OffsetDateTime inicioActual,
                                    UUID odontologoId,
                                    String odontologo,
                                    UUID servicioId,
                                    String servicio,
                                    String paciente,
                                    UUID citaNuevaId) {}
}
