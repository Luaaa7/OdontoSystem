-- Panel de estado del equipo (/estado): lo que el equipo puede crear y editar desde el panel.
-- Solo lo lee y escribe el backend (RLS activo sin políticas: la Data API de Supabase no lo expone).

-- Avisos que la web y la app muestran como banner durante su vigencia (mantenimientos, novedades, incidentes).
CREATE TABLE avisos_sistema (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    titulo         VARCHAR(80)  NOT NULL,
    mensaje        VARCHAR(280) NOT NULL,
    tipo           VARCHAR(20)  NOT NULL,
    mostrar_web    BOOLEAN      NOT NULL DEFAULT TRUE,
    mostrar_app    BOOLEAN      NOT NULL DEFAULT TRUE,
    desde          TIMESTAMPTZ  NOT NULL,
    hasta          TIMESTAMPTZ  NOT NULL,
    creado_en      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    actualizado_en TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_aviso_tipo   CHECK (tipo IN ('MANTENIMIENTO', 'INFORMATIVO', 'URGENTE')),
    CONSTRAINT ck_aviso_fechas CHECK (hasta > desde),
    CONSTRAINT ck_aviso_canal  CHECK (mostrar_web OR mostrar_app)
);
CREATE INDEX idx_avisos_sistema_vigencia ON avisos_sistema (hasta, desde);
ALTER TABLE avisos_sistema ENABLE ROW LEVEL SECURITY;

-- Nota del equipo sobre una caída que registró UptimeRobot (qué pasó y cómo se resolvió).
CREATE TABLE notas_caida (
    monitor        VARCHAR(100) NOT NULL,
    inicio         TIMESTAMPTZ  NOT NULL,
    texto          VARCHAR(500) NOT NULL,
    actualizado_en TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_notas_caida PRIMARY KEY (monitor, inicio)
);
ALTER TABLE notas_caida ENABLE ROW LEVEL SECURITY;

-- Umbrales del panel: desde cuándo la velocidad o los errores pasan a amarillo o rojo.
CREATE TABLE ajustes_panel (
    clave          VARCHAR(40)   PRIMARY KEY,
    valor          NUMERIC(10, 2) NOT NULL,
    actualizado_en TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_ajuste_positivo CHECK (valor >= 0)
);
INSERT INTO ajustes_panel (clave, valor) VALUES
    ('p95_alerta_ms', 1000), ('p95_critico_ms', 2000),
    ('errores_alerta_pct', 1), ('errores_critico_pct', 5);
ALTER TABLE ajustes_panel ENABLE ROW LEVEL SECURITY;

-- Mensajes que el chatbot no entendió y que el equipo ya revisó (para no volver a mirarlos).
CREATE TABLE chatbot_revisados (
    texto       VARCHAR(200) PRIMARY KEY,
    revisado_en TIMESTAMPTZ  NOT NULL DEFAULT now()
);
ALTER TABLE chatbot_revisados ENABLE ROW LEVEL SECURITY;
