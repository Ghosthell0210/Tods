# ToDus VPN Cliente

Cliente VPN nativo Android (Kotlin + XML Views + `VpnService` + WebRTC DataChannel `todus-vpn`) compatible con `rtcvpn_server.py` y `xproto.py`.

## Compilar el APK en GitHub Actions (sin Android Studio ni ZIPs)

El proyecto Android nativo ya está en la raíz de este repositorio (`settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `app/` y `.github/workflows/build-apk.yml`).

1. Sincroniza o sube este repositorio a GitHub (rama `main` o `master`).
2. Configura estos 4 **GitHub Secrets obligatorios** en *Settings → Secrets and variables → Actions* para la firma Release permanente:
   - `ANDROID_KEYSTORE_BASE64`
   - `ANDROID_KEYSTORE_PASSWORD`
   - `ANDROID_KEY_ALIAS`
   - `ANDROID_KEY_PASSWORD`
3. Abre la pestaña **Actions** en GitHub; el workflow **Build Android APK** ejecutará los tests de contrato, descargará `hev-socks5-tunnel.aar`, calculará la versión automáticamente (`versionCode = GITHUB_RUN_NUMBER`, `versionName = tag` sin `v` o `1.0.<run>`), compilará con JDK 17 + Gradle 8.7 + R8, verificará con `apksigner` que ambos APKs compartan el mismo certificado SHA-256, limpiará el keystore temporal y publicará:
   - `app-arm64-v8a-release.apk` (celulares modernos de 64 bits)
   - `app-armeabi-v7a-release.apk` (celulares de 32 bits)
4. (Opcional) Para publicarlos también en **Releases**, crea y sube el tag `v1.0.0`:
   ```bash
   git tag -a v1.0.0 -m "Release v1.0.0"
   git push origin v1.0.0
   ```

> Los archivos web (`package.json`, `vite.config.ts`, `index.html`, `src/`) solo existen para la vista previa de este entorno; Gradle y GitHub Actions los ignoran al compilar el APK.

## Uso en el teléfono

- Instala el APK correspondiente a la arquitectura de tu teléfono (`arm64-v8a` en la mayoría de Android 10+). Mientras se compile con la misma llave `ANDROID_KEYSTORE_*`, podrás actualizar encima sin desinstalar (si venías de una compilación antigua con llave `debug`, desinstálala una vez).
- Introduce **tu número** (`53XXXXXXXX`), tu **secreto** y el **número del servidor** de tu socio (`53XXXXXXXX`) en **Ajustes** (la tarjeta **Cuenta y puerto** inicia contraída con resumen enmascarado).
- Elige modo **VPN** (sistema completo mediante `tun0` + `hev-socks5-tunnel`) o **SOCKS5** (proxy local `127.0.0.1:1080`).
- Usa la pestaña **Apps** para buscar, filtrar y activar o desactivar qué aplicaciones pasan por la VPN (*split tunneling*), y en **Ajustes** configura reconexión automática, perfiles y tema **Auto / Claro / Oscuro**.
- Pulsa **Conectar** y consulta en vivo tiempo de sesión, subida, bajada, latencia RTT y conexiones TCP activas (los logs se despliegan en el panel inferior).

## Nota importante sobre UDP y DNS

`rtcvpn_server.py` solo reenvía conexiones **TCP** (`asyncio.open_connection`). El modo **VPN** excluye automáticamente la propia app (`addDisallowedApplication`) para evitar bucles con auth/XMPP/TURN; si una app depende de UDP/DNS directo, usa el modo **SOCKS5** o agrega soporte UDP/DNS-over-TCP en el servidor.
