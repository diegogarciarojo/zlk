# Z-LK — Zenith Link

**Z-LK** es un plugin para [ZenithProxy](https://github.com/rfresh2/ZenithProxy) que enlaza cada proxy con el panel
**[Z-UI](https://github.com/diegogarciarojo/zui)**. A ese enlace lo llamamos **zenlace**.

Con un zenlace activo, el panel:

- muestra el proxy igual que lo ves en Discord: nombre (`SrBig | ZenithProxy`), avatar y estado
  (`469 / 592 - ETA: 30:00:33`, `2b2t [03:12:45]`, `Disconnected`…);
- muestra su IP pública, la salida de `.status`, si tiene prioridad y el tiempo que le queda de sesión;
- ejecuta cualquier comando de ZenithProxy desde la interfaz (activeHours, whitelist, friends, via, autoreply…);
- aplica **betterWaking**: el reparto automático de conexiones para que cada cuenta juegue lo máximo posible.

> Los plugins solo funcionan en el canal **`java`** de ZenithProxy. El canal `linux` (binario nativo) no carga plugins.

## Requisitos

| | |
|---|---|
| ZenithProxy | canal `java`, Minecraft 1.21.4 (probado contra `3.8.3+java.1.21.4.pre`, compatible con `3.8.2+java.1.21.4`) |
| Java | 21 o superior (el mismo que usa ZenithProxy) |
| Red | salida HTTPS hacia el puerto del panel. **No hace falta abrir ningún puerto** en las instancias de los proxies |

## Instalación

1. Descarga `Z-LK-<versión>.jar` de [Releases](https://github.com/diegogarciarojo/zlk/releases).
2. Cópialo a la carpeta `plugins/` que está junto al launcher de ZenithProxy.
3. Reinicia ZenithProxy (no hay recarga en caliente de plugins).
4. Comprueba que cargó: en el log aparece `Z-LK 1.0.0 loaded (not linked yet)`.

Si tu ZenithProxy está en el canal `linux`, cámbialo a `java` con `.channel set java 1.21.4` y reinicia.

## Crear el zenlace

1. En Z-UI abre **Proxies → Zenlace**, elige cuánto tiempo será válido el token y pulsa **Generar**.
2. En cada proxy (Discord, terminal o in-game) ejecuta:

   ```
   .zLK zenlace zlk1.eyJ1IjoiaHR0cHM6Ly9...
   ```

   El primer literal no distingue mayúsculas, así que `.zlk zenlace …` también funciona.
   Desde Discord necesitas el rol de *account owner* de ZenithProxy (el mismo que exigen `.connect` o `.whitelist`).
3. El proxy aparece en Z-UI al instante, con su nombre de Discord, avatar y estado.

### Reglas del token

- **Un solo token** para todos tus proxies, **sin límite de usos**. Su único límite es la validez que eliges en el panel.
- Generar un token nuevo invalida el anterior. Los proxies ya enlazados **no se ven afectados**.
- Un zenlace **no caduca nunca**, aunque el token haya caducado: sobrevive a reinicios de ZenithProxy, reinicios de la instancia EC2,
  actualizaciones de ZenithProxy o del plugin y cambios de configuración.
- El zenlace solo termina cuando **desvinculas el proxy desde el panel**. Si el panel está caído, el plugin sigue reintentando
  (espera exponencial hasta 5 minutos) y nunca borra el enlace por su cuenta.
- Para volver a enlazar un proxy (por ejemplo, a otro panel) basta con ejecutar de nuevo `.zLK zenlace <token>`.
  El panel reconoce el proxy por su `instanceId` y no lo duplica.

## Comandos

| Comando | Descripción |
|---|---|
| `.zLK zenlace <token>` | Crea (o rehace) el zenlace con el panel del token. |
| `.zLK status` | Estado del zenlace: panel, ID del proxy, conectado o no, último error y directivas de betterWaking activas. |
| `.zLK` | Igual que `status`. |

## Cómo funciona

```
 Proxy (EC2, cuenta AWS A) ─┐
 Proxy (EC2, cuenta AWS B) ─┼── WSS saliente (TLS) ──►  Z-UI  (puerto y certificado del panel)
 Proxy (EC2, cuenta AWS C) ─┘
```

1. **Alta** – `.zLK zenlace <token>` hace `POST <panel>/zenlace/enroll` con el ID y el secreto del token.
   El panel comprueba el token y devuelve una **credencial propia de ese proxy**. El token no se guarda en el proxy.
2. **Conexión** – el plugin abre un WebSocket `wss://<panel>/zenlace/ws` con `Authorization: Bearer <proxyId>.<credencial>`.
   Es una conexión saliente, así que funciona entre cuentas de AWS distintas, detrás de NAT y sin tocar Security Groups
   de los proxies.
3. **Estado** – cada 10 s, y al instante ante cualquier evento (conexión, cola, desconexión, prio, reinicio de 2b2t…),
   el plugin envía su estado. El avatar se envía solo cuando cambia.
4. **Comandos** – el panel envía líneas de comando que se ejecutan con el mismo motor que Discord y la terminal;
   la respuesta (embed y texto) vuelve al panel.
5. **Árbol de comandos** – el plugin exporta el árbol de comandos de *tu* versión de ZenithProxy (subcomandos, argumentos,
   tipos, límites). El panel genera los formularios a partir de él, así que cuando ZenithProxy añade comandos u opciones
   aparecen en el panel sin actualizar nada.

### betterWaking

El panel nunca desconecta a ciegas. Envía **directivas** que el plugin aplica localmente y guarda en disco, así se respetan
aunque se corte la red con el panel:

| Directiva | Efecto |
|---|---|
| `hold` | Tras la expulsión por fin de sesión (8 h), no reconectar hasta la hora indicada. |
| `holdNow` | Si está desconectado, no conectar hasta la hora indicada. |
| `endSessionAt` | Terminar la sesión cuando le quede X tiempo y reconectar tras una espera. |
| `requeue` | Reiniciar la cola **solo** si lleva invertido menos de lo permitido (nunca tira una cola avanzada). |
| `connect` | Conectar ahora o a una hora concreta. |
| `clear` | Anular todas las directivas. |

- Las cuentas con **prioridad** rechazan todas las directivas salvo `connect` y `clear`.
- Todas caducan solas (máximo 24 h) y el plugin siempre deja al menos 75 s entre desconexión y reconexión,
  para no activar el *queue skip* de 2b2t.
- Las desconexiones del plugin llevan el prefijo `[betterWaking]`. Así el panel distingue sus propias acciones del fin
  normal de sesión, de activeHours, de reinicios de 2b2t, de expulsiones y de caídas de red.

## Seguridad

- **Solo HTTPS.** `http://` se acepta únicamente hacia `localhost` (desarrollo).
- **Certificado autofirmado:** el token puede incluir la huella SHA-256 del certificado del panel; el plugin
  solo acepta ese certificado (*pinning*).
- **El token no se guarda.** El proxy guarda una credencial propia que el panel almacena solo como hash. Desvincular el proxy
  la invalida al momento; las credenciales de los demás proxies no cambian.
- **El panel puede ejecutar comandos en el proxy.** Protege el panel como protegerías tu cuenta de Discord con el bot:
  contraseña fuerte, 2FA y HTTPS.
- El plugin **no** lee ni envía tus credenciales de Minecraft, el token del bot de Discord ni nada fuera de lo descrito.

### Qué se guarda en disco

`plugins/config/z-lk.json` (lo gestiona ZenithProxy):

```json
{
  "instanceId": "…uuid aleatorio…",
  "zenlace": { "panelUrl": "https://…/", "certPin": "", "proxyId": 12, "credential": "…", "linkedAt": 1764633600, "panelName": "Z-UI" },
  "directives": { "holdAfterKickUntil": 0, "connectNotBefore": 0, "pendingConnectAt": 0, "endSessionAtRemaining": 0, "endSessionWait": 0, "expiresAt": 0 }
}
```

`credential` da acceso al panel como ese proxy: no compartas este archivo. Si lo borras, el proxy pierde el zenlace
y tendrás que volver a ejecutar `.zLK zenlace <token>`.

## Compilar

Necesitas JDK 25 (Gradle descarga el toolchain si no lo tienes). El jar resultante funciona en Java 21+.

```bash
./gradlew build          # Linux / macOS
gradlew.bat build        # Windows
```

El jar queda en `build/libs/Z-LK-<versión>.jar`.

La versión de ZenithProxy contra la que se compila se elige en `gradle.properties`:

```properties
mc=1.21.4
# "<mc>-SNAPSHOT" = la build más reciente de ese Minecraft. Para fijar una versión: zenith_version=3.8.2+1.21.4
zenith_version=1.21.4-SNAPSHOT
```

Para probar el plugin en un ZenithProxy de desarrollo: `./gradlew run` (deja el jar en `run/plugins/`).

## Publicar una versión

1. Sube `plugin_version` en `gradle.properties`.
2. En GitHub → Actions → **Publish Plugin** → *Run workflow*. Crea la Release con el jar adjunto.

## Licencia

[AGPL-3.0](LICENSE), la misma licencia que ZenithProxy.
