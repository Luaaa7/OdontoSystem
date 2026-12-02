-- Propuesta de cambio de horario: el odontólogo no puede atender una cita y le propone al paciente de 1 a 3 horarios
-- libres. La cita no cambia hasta que el paciente responde:
--   ACEPTADA  el paciente eligió un horario (propuesto u otro libre); cita_nueva_id apunta a la cita reprogramada.
--   RECHAZADA el paciente prefirió cancelar: la cita se cancela con devolución del depósito.
--   VENCIDA   el paciente no respondió antes de vence_en: la cita se cancela con devolución del depósito.
--   ANULADA   la cita se canceló, se atendió o se reprogramó por otro camino mientras la propuesta esperaba.
-- Solo lo lee y escribe el backend (RLS activo sin políticas: la Data API de Supabase no lo expone).
CREATE TABLE propuestas_reprogramacion (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cita_id        UUID         NOT NULL REFERENCES citas (id) ON DELETE CASCADE,
    odontologo_id  UUID         NOT NULL REFERENCES usuarios (id) ON DELETE CASCADE,
    horario_1      TIMESTAMPTZ  NOT NULL,
    horario_2      TIMESTAMPTZ,
    horario_3      TIMESTAMPTZ,
    mensaje        VARCHAR(500),
    estado         VARCHAR(20)  NOT NULL DEFAULT 'PENDIENTE',
    vence_en       TIMESTAMPTZ  NOT NULL,
    cita_nueva_id  UUID REFERENCES citas (id) ON DELETE SET NULL,
    creado_en      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    respondido_en  TIMESTAMPTZ,
    CONSTRAINT ck_propuesta_estado CHECK (estado IN ('PENDIENTE', 'ACEPTADA', 'RECHAZADA', 'VENCIDA', 'ANULADA')),
    CONSTRAINT ck_propuesta_horarios CHECK (horario_3 IS NULL OR horario_2 IS NOT NULL)
);
-- Una sola propuesta esperando respuesta por cita
CREATE UNIQUE INDEX uq_propuesta_pendiente_por_cita ON propuestas_reprogramacion (cita_id) WHERE estado = 'PENDIENTE';
-- La tarea que vence propuestas solo mira las pendientes
CREATE INDEX idx_propuestas_pendientes_vence ON propuestas_reprogramacion (vence_en) WHERE estado = 'PENDIENTE';
-- Para no contar como reprogramación del paciente la que aceptó por una propuesta
CREATE INDEX idx_propuestas_cita_nueva ON propuestas_reprogramacion (cita_nueva_id) WHERE cita_nueva_id IS NOT NULL;
ALTER TABLE propuestas_reprogramacion ENABLE ROW LEVEL SECURITY;
