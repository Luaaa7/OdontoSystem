# Mantenimiento de OdontoSystem

Cómo se mantiene el sistema funcionando sin intervención manual: **tareas programadas (cronjobs)**,
**respaldos**, **scripts** y la **publicación de la app móvil**. El monitoreo (qué se mide y cómo se alerta) está en
[MONITOREO.md](MONITOREO.md).

## 1. Tareas programadas (cronjobs)

Hay dos tipos: las de **GitHub Actions** (un `cron` en el workflow, corre en los servidores de GitHub) y las del
**backend** (`@Scheduled` de Spring, corren dentro de la aplicación en Railway). Las horas son de Lima.

| Tarea | Dónde | Cuándo | Qué hace |
|---|---|---|---|
| Respaldo de la base | `.github/workflows/backup-db.yml` | Domingos 03:17 | Copia completa, cifrada y con prueba de restauración (ver sección 2) |
| `TareasCitas` | backend | Cada 1 min | Cancela las reservas que no pagaron el depósito en 15 minutos y libera el turno |
| `TareasCitas.vencerPropuestas` | backend | Cada 5 min | Cancela con devolución completa las citas cuyo cambio de horario (propuesto por el odontólogo) el paciente no respondió hasta 2 h antes |
| `TareasRecordatorios` | backend | Cada 5 min y cada 1 min | Programa los recordatorios de las citas confirmadas y envía los que ya llegaron a su hora |
| `TareasAsistencia` | backend | Todos los días 06:30 | Pregunta «¿atiendes hoy?» a los odontólogos con citas sin confirmar |
| `TareasReembolsos` | backend | Cada 30 min | Reintenta en Mercado Pago las devoluciones que quedaron pendientes |
| `TareasVerificacion` | backend | Cada 30 min | Reintenta la verificación COP que falló por la red y revisa los observados con RENIEC |
| `TareasLiquidaciones` | backend | Cada 1 h | Resuelve plazos vencidos (apelaciones, reclamos, asistencia) y paga las liquidaciones que cumplieron su plazo |
| `MuestreoRendimiento` | backend | Cada 30 s | Mide la velocidad de la API para el panel de estado |
| `TelemetriaWebService.limpiar` | backend | Todos los días 04:20 | Borra la telemetría de la web y de la app de más de 30 días (y los celulares que no abren la app hace 30 días) |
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
| Librerías sin uso | Se quitan en vez de parchearlas: en la web se eliminaron `ai`, `@ai-sdk/*`, `streamdown`, `zod` y `@hookform/resolvers` (ningún archivo los usaba), y los avisos bajaron de 18 a 3. Ojo: `npm uninstall` de un paquete que otro exige (como `zod`, pedido por `ai`) no sirve, npm lo vuelve a instalar |
| Pendiente | Web 3 y app 6 avisos, todos de `vitest` y `vite` (solo desarrollo). Se resuelven subiendo a Vitest 5 y Vite 8 en un PR aparte, porque son versiones mayores |
| Código | SonarCloud en cada PR: Quality Gate con cobertura ≥ 80 % y calificación A en seguridad para el código nuevo |

## 5. App móvil (Android)

La app (repositorio `APPFRONTENDODONTO`, React + Capacitor) no está en Google Play: se instala desde un APK que se
publica en GitHub Releases. Pasos detallados en `DESPLIEGUE_APP.md` de ese repositorio.

| Práctica | Cómo se cumple |
|---|---|
| Versionado | `versionCode` (número entero) y `versionName` en `android/app/build.gradle`. Versión actual: **1.2** (`versionCode 3`). Se suben en cada entrega: Android no instala encima una versión con `versionCode` igual o menor |
| APK firmado | Cada versión se genera como *release* firmado con el keystore del equipo. Un APK sin firmar no se instala en ningún celular |
| Custodia de la llave | El `.jks` y sus contraseñas se guardan **fuera del repositorio** (el repositorio es público) y con copia aparte. Si se pierde, la app ya no se puede actualizar: habría que desinstalarla en cada celular |
| Llaves fuera de git | `android/.gitignore` bloquea `*.jks`, `*.keystore`, `keystore.properties` y la carpeta `app/release/`, donde Android Studio deja el APK firmado |
| Servicios de Google | La huella SHA-1 de la llave de release tiene que estar registrada en Google Cloud: en el cliente OAuth Android (sin ella, «Continuar con Google» vuelve al login sin mensaje) y en la API key de Firebase (notificaciones push). Si cambia la llave, hay que registrar la nueva |
| Versión en el panel | Al abrirse, la app informa su versión (id al azar, sin datos del usuario). En Railway, `APP_VERSION_ACTUAL` = la versión publicada: el panel marca las demás como desactualizadas |
| Publicación | Release `vX.Y` en GitHub con el archivo **`OdontoSystem.apk`** (nombre fijo). El enlace `releases/latest/download/OdontoSystem.apk` siempre entrega la última versión |
| Descarga desde la web | El login muestra «Descargar la app» en Android y un **código QR** en la computadora; ambos llevan a `/app`, con los pasos de instalación. `VERSION_APP` y `TAMANO_APK` (`src/lib/app-movil.ts` de la web) son solo informativos y se actualizan con cada versión |
| Ícono y splash | Se generan desde `assets/` con `@capacitor/assets` (`DESPLIEGUE_APP.md`, sección F) |
| Barras del sistema | `index.html` no usa `viewport-fit=cover`: así Capacitor deja el espacio de la barra de estado y de navegación en cualquier versión del WebView. Con `cover`, en WebView 140 o superior la app quedaba debajo de las barras |

**Antes de publicar una versión**, instalarla en un celular y comprobar: en *Ajustes → Apps → OdontoSystem* que la
versión sea la nueva; que entre con «Continuar con Google»; que llegue una notificación; y que no quede nada debajo de
las barras del sistema. Después de publicarla, descargarla desde el QR de la web y repetir la comprobación de versión.

## 6. Rutina sugerida

| Frecuencia | Qué revisar |
|---|---|
| Diaria | Panel `/estado`: sección «Necesita atención» |
| Semanal (lunes) | Que el respaldo del domingo esté en verde y su prueba de restauración diga ✅ |
| Mensual | `npm audit` en la web y la app; avisos de Dependency-Check del backend; plan de Supabase y Railway |
| Por cada cambio | PR con pruebas, Sonar y Seguridad en verde antes de unir |
| Por cada versión de la app | Subir `versionCode` y `versionName`, generar el APK firmado con la misma llave, publicarlo como `OdontoSystem.apk` y comprobar la versión instalada (sección 5) |
