# Rendimiento de la API: medición del 03/12/2026

El 03/12/2026 el panel `/estado` marcó **«El sistema responde lento»** (p95 ≥ 2 s). Este documento registra cómo se
midió, qué se encontró, qué se corrigió y qué queda pendiente. Sirve como referencia para la siguiente medición.

## 1. Resumen

| | |
|---|---|
| **Síntoma** | p95 de la API entre 1,9 s y 2,4 s (umbral crítico: 2 s), con 3 a 27 peticiones por minuto |
| **Causa 1 (corregida)** | `GET /api/citas/mias` hacía una consulta por cada cita reprogramada para saber si venía de una propuesta. Corregido en el PR #43 (una sola consulta para toda la lista): el p95 bajó de 2,04 s a 1,86 s |
| **Causa 2 (pendiente)** | Distancia: la API está en **Railway US East** y la base en **Supabase São Paulo**. Cada viaje a la base tarda ~0,2 s (el chequeo más simple de la base marca 0,23 s en el panel) y una petición normal hace 4 a 6 viajes |
| **Ajuste aplicado** | `SPRING_DATASOURCE_HIKARI_MINIMUMIDLE=10` en Railway: las 10 conexiones quedan abiertas y nadie espera a que se abra una hasta São Paulo (abrir una tarda hasta 0,8 s) |

## 2. Cómo se midió (sin Grafana)

Con las métricas de Micrometer en `/actuator/prometheus` (usuario `METRICAS_USUARIO`, contraseña `METRICAS_PASSWORD`
de Railway). El script calcula el promedio por ruta desde el último despliegue: `suma de tiempos / cantidad`.
Antes de correrlo se navegó 10 minutos por la web y la app como paciente y como odontólogo.

```powershell
# medir-rutas.ps1 — pide la contraseña sin mostrarla y no la guarda
$segura = Read-Host "METRICAS_PASSWORD" -AsSecureString
$p = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($segura))
$m = curl.exe -s -u "grafana:$p" https://odontosystem-production.up.railway.app/actuator/prometheus
$p = $null
$sum = @{}; $cnt = @{}
foreach ($l in ($m -join "`n") -split "`n") {
    if ($l -match '^http_server_requests_seconds_(sum|count)\{.*method="(\w+)".*uri="([^"]+)".*\} ([0-9.eE+-]+)') {
        $k = "$($matches[2]) $($matches[3])"
        if ($matches[1] -eq 'sum') { $sum[$k] += [double]$matches[4] } else { $cnt[$k] += [double]$matches[4] }
    }
}
$cnt.Keys | Where-Object { $_ -like '*/api/*' -and $_ -notlike '*/api/estado*' -and $cnt[$_] -gt 0 } |
    ForEach-Object { [pscustomobject]@{ Ruta = $_; Veces = $cnt[$_]; PromedioS = [math]::Round($sum[$_] / $cnt[$_], 2) } } |
    Sort-Object PromedioS -Descending | Select-Object -First 15 | Format-Table -AutoSize
```

Nunca pegar la contraseña en un chat ni guardarla en el repositorio. Los contadores vuelven a cero con cada
despliegue o reinicio: medir después de unos minutos de uso.

## 3. Resultados (03/12/2026, versión `e285a71`, después del PR #43)

| Ruta | Veces | Promedio | Qué hace | Por qué tarda |
|---|---:|---:|---|---|
| `POST /api/citas/{citaId}/pagar` | 1 | 3,37 s | Pagar el depósito | Bloquea la cita (`FOR UPDATE`), guarda el pago, cambia el estado y registra eventos: muchas escrituras seguidas |
| `POST /api/chatbot/mensaje` | 1 | 2,62 s | Mensaje a OdontoBot | Lee la sesión, el historial y los datos de la respuesta, y guarda los mensajes |
| `POST /api/citas` | 1 | 2,37 s | Reservar | Valida reputación, reservas pendientes, horario y servicio antes de guardar |
| `GET /api/odontologos/yo/reclamos` | 1 | 2,28 s | Reclamos del odontólogo | Una sola medición; repetir |
| `GET /api/odontologos/yo/perfil` | 2 | 1,79 s | Perfil del odontólogo | Carga servicios, horarios y especialidades por separado |
| `GET /api/odontologos/{id}` | 2 | 1,51 s | Perfil público | Igual: varias colecciones, una consulta cada una |
| `GET /api/odontologos/yo/horarios` | 2 | 1,26 s | Horarios | Consulta simple: casi todo es distancia |
| `GET /api/odontologos/yo/fotos` | 1 | 1,24 s | Fotos del consultorio | Consulta simple: casi todo es distancia |
| `GET /api/odontologos/yo/liquidaciones` | 1 | 1,23 s | Liquidaciones | Consulta simple: casi todo es distancia |
| `GET /api/citas/mias` | 33 | 1,14 s | Mis citas | Ya corregida en #43 (antes 2,12–2,54 s). Quedan ~5 viajes: usuario, citas, paciente, propuestas, commit |
| `GET /api/odontologos/yo/citas` | 11 | 1,13 s | Agenda | Igual que Mis citas |
| `GET /api/citas/mias/propuestas` | 3 | 1,02 s | Propuestas pendientes | Consulta simple: casi todo es distancia |
| `GET /api/odontologos/yo/apelaciones` | 1 | 0,99 s | Apelaciones | Consulta simple |
| `GET /api/odontologos/yo/reportes-ausencia` | 1 | 0,98 s | Reportes de ausencia | Consulta simple |
| `GET /api/reclamos/mios` | 2 | 0,97 s | Reclamos del paciente | Consulta simple |

**Lectura:** hasta las consultas más simples tardan cerca de 1 s. Ese piso es la distancia US East ↔ São Paulo
(~0,2 s por viaje × 4–5 viajes: buscar al usuario del token, la consulta, las relaciones y el commit). Las rutas
que escriben o cargan varias colecciones suben a 1,5–3,4 s.

## 4. Plan de mejora (después de la exposición; código congelado hasta entonces)

| # | Mejora | Efecto esperado | Riesgo / condición |
|---|---|---|---|
| A | **Mover la base a Supabase East US (N. Virginia)**, junto a Railway: proyecto nuevo con PostGIS, `pg_dump`/`pg_restore` con el script del respaldo, cambiar la URL en Railway y dejar São Paulo de respaldo una semana. Los archivos están en Cloudinary, solo se mueve la base | Cada viaje pasa de ~0,2 s a ~0,002 s. Se espera p95 < 0,5 s en todas las rutas | Ventana de mantenimiento de 2–3 h con aviso desde el panel. Es la solución de fondo |
| B | Caché del usuario del token (evita `findByCorreo` en cada petición), **borrando al usuario de la caché al desactivarlo o cambiarle el rol** | ~0,2 s menos por petición | La desactivación debe seguir siendo inmediata. Con A casi no hace falta |
| C | `spring.jpa.properties.hibernate.default_batch_fetch_size=50` y `@EntityGraph` en perfil y perfil público | Las colecciones se cargan en 1–2 consultas en lugar de una por colección | Bajo; revisar con los tests de perfil |

## 5. Cómo verificar después de cada mejora

1. Desplegar y navegar 10 minutos como paciente y odontólogo.
2. Correr el script de la sección 2 y comparar con la tabla de la sección 3.
3. En el panel `/estado`, «Velocidad de respuesta» debe quedar por debajo de 1 s (verde).
