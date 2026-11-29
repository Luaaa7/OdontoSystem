-- Panel de estado: secciones «Web y app» y «Notificaciones» con datos reales.
--
-- 1) web_vitals: una fila por página vista en la web, con lo que midió el navegador del usuario al salir de ella
--    (LCP: cuánto tardó en verse; INP: cuánto tardó en reaccionar a un clic; CLS: cuánto se movió la página).
-- 2) errores_web: un error de JavaScript que vio un usuario. El mensaje llega sin correos ni números largos.
-- Ninguna de las dos guarda quién era el usuario, su IP ni la URL completa: solo la ruta con los ids reemplazados.
-- Se borran solas a los 30 días (tarea diaria del backend).
--
-- 3) registro_notificaciones.detalle: por qué falló un envío, para mostrarlo en el panel.

CREATE TABLE web_vitals (
    id        BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ruta      VARCHAR(120) NOT NULL,
    lcp_ms    INTEGER CHECK (lcp_ms BETWEEN 0 AND 60000),
    inp_ms    INTEGER CHECK (inp_ms BETWEEN 0 AND 60000),
    cls       NUMERIC(6, 3) CHECK (cls BETWEEN 0 AND 100),
    navegador VARCHAR(30)  NOT NULL,
    creado_en TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT ck_web_vitals_alguna_medida CHECK (lcp_ms IS NOT NULL OR inp_ms IS NOT NULL OR cls IS NOT NULL)
);

CREATE INDEX idx_web_vitals_creado ON web_vitals (creado_en);

CREATE TABLE errores_web (
    id        BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    mensaje   VARCHAR(300) NOT NULL,
    ruta      VARCHAR(120) NOT NULL,
    navegador VARCHAR(30)  NOT NULL,
    creado_en TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_errores_web_creado ON errores_web (creado_en);

COMMENT ON TABLE web_vitals IS
    'Panel de estado: velocidad medida en los navegadores (una fila por página vista). Sin datos del usuario. Se borra a los 30 días.';
COMMENT ON TABLE errores_web IS
    'Panel de estado: errores de JavaScript vistos por los usuarios, sin datos personales. Se borra a los 30 días.';

ALTER TABLE registro_notificaciones ADD COLUMN detalle VARCHAR(200);

-- Igual que las demás tablas: fuera del alcance de la Data API de Supabase (solo Spring Boot las usa).
ALTER TABLE web_vitals ENABLE ROW LEVEL SECURITY;
ALTER TABLE errores_web ENABLE ROW LEVEL SECURITY;
