package com.odontosystem.OdontoSystem.citas;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Tareas automáticas de la agenda (System Jobs del A2). */
@Component
public class TareasCitas {

    private static final Logger log = LoggerFactory.getLogger(TareasCitas.class);

    private final CitaService citaService;

    private final PropuestaReprogramacionService propuestas;

    public TareasCitas(CitaService citaService, PropuestaReprogramacionService propuestas) {
        this.citaService = citaService;
        this.propuestas = propuestas;
    }

    /** Cada minuto: las reservas que no pagaron el depósito en 15 minutos se cancelan y el turno se libera. */
    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void vencerReservasSinPago() {
        try {
            int vencidas = citaService.vencerReservasSinPago();
            if (vencidas > 0) {
                log.info("Se liberaron {} reservas que no se pagaron a tiempo", vencidas);
            }
        } catch (RuntimeException e) {
            log.error("Falló la tarea de vencer reservas sin pago", e);
        }
    }

    /**
     * Cada 5 min: las propuestas de cambio de horario que el paciente no respondió a tiempo (2 h antes de la cita).
     * La cita se cancela con devolución completa; si ya se había cancelado o movido, la propuesta solo se anula.
     * Se procesan de a una: si una falla, las demás siguen.
     */
    @Scheduled(fixedDelay = 300_000, initialDelay = 150_000)
    public void vencerPropuestas() {
        int canceladas = 0;
        for (java.util.UUID id : propuestas.vencidas()) {
            try {
                if (propuestas.vencer(id)) {
                    canceladas++;
                }
            } catch (RuntimeException e) {
                log.error("No se pudo vencer la propuesta de cambio de horario {}", id, e);
            }
        }
        if (canceladas > 0) {
            log.info("Se cancelaron {} citas cuyo cambio de horario no se respondió a tiempo", canceladas);
        }
    }
}
