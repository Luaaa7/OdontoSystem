# Mantenimiento de OdontoSystem

Cómo se mantiene el sistema funcionando sin intervención manual: **tareas programadas (cronjobs)**,
**respaldos** y **scripts**. El monitoreo (qué se mide y cómo se alerta) está en [MONITOREO.md](MONITOREO.md).

## 1. Tareas programadas (cronjobs)

Hay dos tipos: las de **GitHub Actions** (un `cron` en el workflow, corre en los servidores de GitHub) y las del
**backend** (`@Scheduled` de Spring, corren dentro de la aplicación en Railway). Las horas son de Lima.

| Tarea | Dónde | Cuándo | Qué hace |
|---|---|---|---|
| Respaldo de la base | `.github/workflows/backup-db.yml` | Domingos 03:17 | Copia completa, cifrada y con prueba de restauración (ver sección 2) |
| `TareasCitas` | backend | Cada 1 min | Cancela las reservas que no pagaron el depósito en 15 minutos y libera el turno |
| `TareasRecordatorios` | backend | Cada 5 min y cada 1 min | Programa los recordatorios de las citas confirmadas y envía los que ya llegaron a su hora |
| `TareasAsistencia` | backend | Todos los días 06:30 | Pregunta «¿atiendes hoy?» a los odontólogos con citas sin confirmar |
| `TareasReembolsos` | backend | Cada 30 min | Reintenta en Mercado Pago las devoluciones que quedaron pendientes |
| `TareasVerificacion` | backend | Cada 30 min | Reintenta la verificación COP que falló por la red y revisa los observados con RENIEC |
| `TareasLiquidaciones` | backend | Cada 1 h | Resuelve plazos vencidos (apelaciones, reclamos, asistencia) y paga las liquidaciones que cumplieron su plazo |
| `MuestreoRendimiento` | backend | Cada 30 s | Mide la velocidad de la API para el panel de estado |
| `TelemetriaWebService.limpiar` | backend | Todos los días 04:20 | Borra la telemetría de la web de más de 30 días |
| `LimpiezaService.limpiar` | backend | Todos los días 04:40 | Borra los tokens de sesión vencidos hace más de 30 días y los códigos de verificación vencidos hace más de 7 |

Las tareas de limpieza corren de madrugada, cuando casi nadie usa el sistema, y dejan en el log cuántas filas
borraron. Los plazos de `LimpiezaService` se pueden cambiar sin tocar código con las variables
`APP_MANTENIMIENTO_DIASTOKENS` y `APP_MANTENIMIENTO_DIASCODIGOS` en Railway.

## 2. Respaldos

Detalle completo y cómo restaurar: [respaldos.md](respaldos.md).

| Práctica | Cómo se cumple |
|---|---|
| Automáticos y regulares | `cron` semanal en GitHub Actions; también se puede sacar uno a mano (**Run workflow**) |
| Tipo | **Completo** (`pg_dump` del esquema `public`: estructura, datos e historial de migraciones). Con el tamaño actual de la base un respaldo completo tarda segundos, por eso no se usan incrementales ni diferenciales |
| Fuera del servidor principal | Se guarda en GitHub (artefacto de 30 días), no en Railway ni en Supabase |
| Seguridad | Cifrado con AES-256 (tiene datos personales de pacientes, Ley N.º 29733); la clave está fuera de GitHub |
| Integridad | `pg_restore --list` comprueba que el archivo se puede leer y se guarda su SHA-256 |
| **Prueba de restauración** | En cada ejecución la copia se restaura en un PostgreSQL vacío y se comparan las filas de cada tabla y la versión de Flyway con producción |
| Aviso si falla | El job sale en rojo y GitHub avisa por correo |

## 3. Scripts

| Script | Para qué |
|---|---|
| `backend/scripts/probar-api.ps1` | Prueba rápida de los endpoints principales después de un cambio o un despliegue |
| `backend/scripts/probar-login.ps1` | Prueba el inicio de sesión y la renovación del token |
| `backend/scripts/probar-correo.ps1` | Comprueba que el proveedor de correo envía |
| `backend/scripts/probar-chatbot.ps1` | Prueba las intenciones del chatbot |
| `backend/mvnw` | Compila y corre las pruebas con la misma versión de Maven en cualquier máquina |
| Workflows de `.github/workflows/` | Pruebas, análisis de seguridad y de calidad (SonarCloud) en cada PR |

El despliegue también está automatizado: al unir un PR a `main`, Railway despliega el backend (Flyway aplica las
migraciones nuevas) y Vercel despliega la web.

## 4. Mantenimiento de dependencias

| Qué | Cómo |
|---|---|
| Backend | OWASP Dependency-Check y OSV-Scanner en cada PR (workflow **Seguridad**) |
| Web y app | `npm audit` antes de cada versión; los avisos de herramientas de desarrollo (vitest, eslint) no llegan al usuario |
| Código | SonarCloud en cada PR: Quality Gate con cobertura ≥ 80 % y calificación A en seguridad para el código nuevo |

## 5. Rutina sugerida

| Frecuencia | Qué revisar |
|---|---|
| Diaria | Panel `/estado`: sección «Necesita atención» |
| Semanal (lunes) | Que el respaldo del domingo esté en verde y su prueba de restauración diga ✅ |
| Mensual | `npm audit` en la web y la app; avisos de Dependency-Check del backend; plan de Supabase y Railway |
| Por cada cambio | PR con pruebas, Sonar y Seguridad en verde antes de unir |
