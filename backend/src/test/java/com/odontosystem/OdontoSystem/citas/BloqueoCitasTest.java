package com.odontosystem.OdontoSystem.citas;

import com.odontosystem.OdontoSystem.entity.EstadoCita;
import com.odontosystem.OdontoSystem.repository.CitaRepository;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.QueryHints;

import java.lang.reflect.Method;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * El pago y la tarea que vence las reservas no se pueden cruzar: el pago bloquea la cita (FOR UPDATE) y la tarea se
 * salta las que están bloqueadas (SKIP LOCKED). Si alguien quita las anotaciones, esta prueba lo avisa.
 */
class BloqueoCitasTest {

    @Test
    @DisplayName("Al pagar, la cita se lee con FOR UPDATE")
    void pagarBloqueaLaCita() throws Exception {
        Method bloquear = CitaRepository.class.getMethod("bloquear", UUID.class);

        assertThat(bloquear.getAnnotation(Lock.class).value()).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
    }

    @Test
    @DisplayName("La tarea de vencer reservas bloquea lo que cancela y se salta lo que alguien está pagando")
    void vencerSeSaltaLasBloqueadas() throws Exception {
        Method vencidas = CitaRepository.class.getMethod("findByEstadoAndCreadoEnBefore",
                EstadoCita.class, OffsetDateTime.class);

        assertThat(vencidas.getAnnotation(Lock.class).value()).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
        assertThat(vencidas.getAnnotation(QueryHints.class).value())
                .anySatisfy(h -> {
                    assertThat(h.name()).isEqualTo("jakarta.persistence.lock.timeout");
                    assertThat(h.value()).isEqualTo("-2"); // SKIP LOCKED
                });
    }
}
