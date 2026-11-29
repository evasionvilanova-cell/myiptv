# MiTV: reproductor IPTV privado para Fire TV Stick

Es una app Android TV propia que usa tu suscripción Xtream (servidor, usuario y contraseña). Los datos de acceso se escriben en la app y se guardan solo en el Fire Stick, nunca en este repositorio.

## Qué hace (v1)
- Inicio de sesión Xtream y comprobación de la suscripción
- Categorías a la izquierda y canales a la derecha, todo navegable con el mando
- Favoritos: mantén pulsado OK sobre un canal
- Reproductor a pantalla completa: arriba y abajo cambian de canal, OK muestra la información del canal
- Si un canal falla en TS, prueba automáticamente con HLS (y al revés)

## Cómo compilar (sin terminal)
1. Sube todos los archivos a un repositorio de GitHub (rama `main`).
2. GitHub Actions compila el APK solo (pestaña **Actions**).
3. Cuando termina, el APK queda en **Releases**, con el nombre `MiTV.apk`.

## Instalar en el Fire Stick
1. Ve a Ajustes → Mi Fire TV → Opciones para desarrolladores y activa **Instalar apps desconocidas** para la app Downloader.
2. Instala **Downloader** desde la tienda de Amazon.
3. En Downloader, escribe:
   `https://github.com/TU_USUARIO/TU_REPO/releases/latest/download/MiTV.apk`
   (esto solo funciona si el repositorio es público; el repo no contiene ningún dato personal).
4. Para actualizar, repite el paso 3. La app se instala encima y conserva los datos de acceso y los favoritos.
