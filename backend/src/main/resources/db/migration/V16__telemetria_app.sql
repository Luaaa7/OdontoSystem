-- Panel de estado, sección «Web y app»: qué versión de la app tiene instalada cada celular.
-- La app no se actualiza sola (se instala un APK desde GitHub Releases), así que el equipo necesita saber
-- cuántos celulares siguen con una versión vieja. Al abrirse, la app manda su versión con un id al azar que
-- genera ella misma: no es el usuario ni el celular real, solo sirve para no contar dos veces al mismo.

CREATE TABLE app_versiones (
    dispositivo CHAR(36)    PRIMARY KEY,
    version     VARCHAR(20) NOT NULL,
    visto_en    TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT ck_app_version_formato CHECK (version ~ '^[0-9]{1,3}(\.[0-9]{1,3}){1,2}$')
);

CREATE INDEX idx_app_versiones_visto ON app_versiones (visto_en);

COMMENT ON TABLE app_versiones IS
    'Panel de estado: versión de la app por celular (id anónimo generado por la app). Sin datos del usuario. Se borra a los 30 días sin verse.';

-- Igual que las demás tablas: fuera del alcance de la Data API de Supabase (solo Spring Boot la usa).
ALTER TABLE app_versiones ENABLE ROW LEVEL SECURITY;
