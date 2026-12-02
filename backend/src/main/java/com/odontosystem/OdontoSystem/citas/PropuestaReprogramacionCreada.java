package com.odontosystem.OdontoSystem.citas;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Se publica cuando el odontólogo propone otro horario (lo escucha notificaciones: correo y push al paciente). */
public record PropuestaReprogramacionCreada(UUID citaId, List<OffsetDateTime> horarios, String mensaje,
                                            OffsetDateTime venceEn) {}
