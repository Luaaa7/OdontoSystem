package com.odontosystem.OdontoSystem.repository;

import com.odontosystem.OdontoSystem.entity.PropuestaReprogramacion;
import com.odontosystem.OdontoSystem.entity.PropuestaReprogramacion.Estado;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PropuestaReprogramacionRepository extends JpaRepository<PropuestaReprogramacion, UUID> {

    Optional<PropuestaReprogramacion> findByCitaIdAndEstado(UUID citaId, Estado estado);

    boolean existsByCitaIdAndEstado(UUID citaId, Estado estado);

    /** Si la cita nació de aceptar una propuesta (no cuenta como reprogramación del paciente). */
    boolean existsByCitaNuevaIdAndEstado(UUID citaNuevaId, Estado estado);

    List<PropuestaReprogramacion> findByOdontologoIdAndEstadoOrderByVenceEnAsc(UUID odontologoId, Estado estado);

    /** Las pendientes de las citas de un paciente (para la app y la web del paciente). */
    @Query("""
            select p from PropuestaReprogramacion p, Cita c
            where c.id = p.citaId and c.paciente.id = :pacienteId and p.estado = :estado
            order by p.venceEn asc""")
    List<PropuestaReprogramacion> delPaciente(@Param("pacienteId") UUID pacienteId, @Param("estado") Estado estado);

    /** Ids de las pendientes cuyo plazo ya pasó (las procesa la tarea de vencimiento, de a una). */
    @Query("select p.id from PropuestaReprogramacion p where p.estado = :estado and p.venceEn <= :ahora")
    List<UUID> vencidas(@Param("estado") Estado estado, @Param("ahora") OffsetDateTime ahora);

    /**
     * De estas citas, cuáles nacieron de una propuesta con ese estado. Una sola consulta para toda la lista: «Mis
     * citas» y la agenda la usan en lugar de preguntar cita por cita (cada consulta cruza hasta São Paulo).
     */
    @Query("select p.citaNuevaId from PropuestaReprogramacion p where p.estado = :estado and p.citaNuevaId in :ids")
    List<UUID> citasNuevasConEstado(@Param("ids") Collection<UUID> ids,
                                    @Param("estado") PropuestaReprogramacion.Estado estado);
}
