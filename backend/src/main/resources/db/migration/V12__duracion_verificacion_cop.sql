-- Panel de estado: cuánto tardó cada consulta al buscador del COP.
-- Sirve para ver si la página del Colegio se está poniendo lenta antes de que empiece a fallar.
-- Columna nueva y opcional: los registros anteriores quedan con NULL y nada más cambia.
ALTER TABLE verificaciones_cop ADD COLUMN duracion_ms INTEGER;

COMMENT ON COLUMN verificaciones_cop.duracion_ms IS
    'Milisegundos que tardó la consulta al buscador del COP en esta corrida (NULL en registros anteriores a V12).';
