package com.odontosystem.OdontoSystem.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * El odontólogo propone de 1 a 3 horarios nuevos para una cita que no puede atender; el paciente decide
 * (tabla propuestas_reprogramacion, V15).
 */
@Entity
@Table(name = "propuestas_reprogramacion")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PropuestaReprogramacion {

    public enum Estado { PENDIENTE, ACEPTADA, RECHAZADA, VENCIDA, ANULADA }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "cita_id", nullable = false, updatable = false)
    private UUID citaId;

    @Column(name = "odontologo_id", nullable = false, updatable = false)
    private UUID odontologoId;

    @Column(name = "horario_1", nullable = false)
    private OffsetDateTime horario1;

    @Column(name = "horario_2")
    private OffsetDateTime horario2;

    @Column(name = "horario_3")
    private OffsetDateTime horario3;

    @Column(name = "mensaje", length = 500)
    private String mensaje;

    @Enumerated(EnumType.STRING)
    @Column(name = "estado", nullable = false, length = 20)
    @Builder.Default
    private Estado estado = Estado.PENDIENTE;

    @Column(name = "vence_en", nullable = false)
    private OffsetDateTime venceEn;

    @Column(name = "cita_nueva_id")
    private UUID citaNuevaId;

    @Column(name = "creado_en", nullable = false, updatable = false)
    private OffsetDateTime creadoEn;

    @Column(name = "respondido_en")
    private OffsetDateTime respondidoEn;

    /** Los horarios propuestos, en orden (1 a 3). */
    public List<OffsetDateTime> horarios() {
        List<OffsetDateTime> lista = new ArrayList<>(3);
        if (horario1 != null) lista.add(horario1);
        if (horario2 != null) lista.add(horario2);
        if (horario3 != null) lista.add(horario3);
        return lista;
    }

    /** Guarda de 1 a 3 horarios (ya validados y ordenados). */
    public void fijarHorarios(List<OffsetDateTime> horarios) {
        horario1 = horarios.size() > 0 ? horarios.get(0) : null;
        horario2 = horarios.size() > 1 ? horarios.get(1) : null;
        horario3 = horarios.size() > 2 ? horarios.get(2) : null;
    }
}
