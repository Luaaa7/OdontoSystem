# Demostración de fallas con el panel de estado

Guion para mostrar en vivo, sin tocar producción, cómo el panel (`/estado`) detecta una falla, explica qué hacer y
vuelve a verde. Ensayar cada caso al menos una vez antes de la exposición.

> **Regla de oro:** nunca se rompe producción. En producción hay pacientes reales: las fallas se provocan con el
> backend corriendo en la laptop, o se muestran con el modo demostración.

## 0. Antes de empezar

| Qué | Cómo comprobarlo |
|---|---|
| Plan B listo | Abrir `https://<web>/estado?demo=1`. No llama al backend: funciona aunque no haya internet estable. |
| Backend local arranca | `cd backend` y `./mvnw spring-boot:run` (Git Bash). Debe decir `Started OdontoSystemApplication`. |
| Web apuntando al local | En `Frontend_OdontoSystem`, archivo `.env.local` con `VITE_API_URL=http://localhost:8080` y `npm run dev`. |
| ¡Ojo con la base! | `application.properties` apunta a la base de **Supabase de producción**. Con el backend local los datos son reales: **no borrar nada** en la demo. Las fallas de abajo no tocan datos. |
| Credenciales del panel | `METRICAS_USUARIO` y `METRICAS_PASSWORD` exportadas en la terminal del backend. |

## 1. «Desactiva el caché» → Redis caído (amarillo)

1. Detener el backend (`Ctrl + C`).
2. Arrancarlo con un Redis que no existe:
   ```bash
   REDIS_HOST=redis-que-no-existe.local ./mvnw spring-boot:run
   ```
3. En el panel, en menos de 30 s:
   - Aviso amarillo: **«Hay 1 cosa que revisar»** (o 2 si además se pone lento).
   - «Necesita atención»: *Redis no responde → las reservas siguen funcionando pero más lentas → Qué hacer: revisar
     Upstash y REDIS_URL en Railway*.
4. **Mostrar que el sistema sigue funcionando**: en otra pestaña, iniciar sesión y reservar con una cuenta de
   prueba. Es la idea clave: el sistema está hecho para seguir sin Redis.
5. Volver: `Ctrl + C` y arrancar sin la variable falsa. En 30 s vuelve a **«Todo funciona»**.

## 2. «Tumba el servidor» → API caída (rojo)

1. Con el panel abierto, detener el backend (`Ctrl + C`).
2. En 30 s el panel muestra:
   - Aviso rojo: **«La API no responde · desde las HH:MM»**.
   - Los datos de abajo se atenúan: son los últimos que llegaron.
   - Botón **«Publicar aviso para los usuarios»** (explicarlo; con la API caída no se puede guardar, en
     producción se publica apenas vuelve).
3. Volver: `./mvnw spring-boot:run`. Cuando arranca, el panel vuelve solo a verde.

> En producción esta misma caída la detecta UptimeRobot (cada 5 min) y manda un correo al equipo; Grafana avisa si
> el p95 pasa de 1 s o los errores del 1 %. Mostrar el correo de una caída real como evidencia.

## 3. «¿Y si el COP se cae o cambia su página?»

No depende de nosotros, así que no se provoca: se muestra.

1. Panel → **Verificación COP**: tabla de verificaciones, «Salud del scraper» y botón **«Reintentar ahora»**.
2. Modo demostración → escenario **«Redis caído»**: también muestra el COP sin responder y 3 odontólogos en espera.
3. Mostrar la prueba automática `ColegioOdontologicoLecturaTest.paginaCambio`: si el COP cambia su tabla, el perfil
   queda **pendiente y se reintenta**, en vez de rechazar a un odontólogo válido.

## 4. «Desactiva o borra algo»

- **Desactivar**: los perfiles de odontólogo se desactivan sin borrarse (`desactivado_en`): dejan de aparecer y la
  información no se pierde. Mostrarlo con una cuenta de prueba.
- **Borrar**:
  - La bitácora de auditoría es inmutable y encadenada con SHA-256: alterar un registro se detecta.
  - Los cambios de estado de las citas quedan registrados solos.
  - En el panel, eliminar un aviso pide confirmación («¿Eliminar? Sí / No»).
- Si insiste en borrar de verdad: **solo datos de prueba creados antes**, nunca pacientes reales. Con el backend
  local apuntando a producción, mejor usar el modo demostración (avisos y notas se borran sin tocar la base).

## 5. Si algo sale mal en vivo

| Problema | Qué hacer |
|---|---|
| El backend local no arranca | Cambiar al modo demostración (`/estado?demo=1`) y seguir con los escenarios. |
| No hay internet | Modo demostración: no necesita la API. |
| El panel pide usuario y contraseña | Son `METRICAS_USUARIO` / `METRICAS_PASSWORD` (no las de una cuenta de la app). |
