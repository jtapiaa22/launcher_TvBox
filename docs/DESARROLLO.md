# Desarrollo

Java puro: sin Gradle y sin AndroidX. El único recurso XML es la ficha del servicio de accesibilidad (`res/`), que Android exige así. El detalle de cómo funciona cada parte está en [LAUNCHER.md](LAUNCHER.md).

| Archivo | Qué hace |
|---|---|
| `Launcher` | Pantalla de inicio, dock, menús, fondos, importar y exportar ajustes. |
| `SettingsPanel` | Panel lateral "Personalizar launcher". |
| `HomeRole` | "Usar como principal": diálogo de Android o, si no alcanza, el servicio de accesibilidad. |
| `HomeService` | Servicio de accesibilidad opcional para el botón Inicio. |
| `Updater` | Busca la última Release de este repo, la baja y la instala. |
| `ApkProvider` | Le presta el APK bajado a la pantalla de instalación de Android. |
| `UpdatedReceiver` | Vuelve al launcher cuando termina la actualización. |

El paquete `com.jgx.launcher` no se cambia: las cajas instaladas dejarían de recibir actualizaciones.

## Compilar

Hace falta el Android SDK (build-tools y una plataforma API 31 o superior) y un JDK 17 o superior.

```powershell
.\build.ps1            # clásica, Android 7.1 y 8   -> build\launcher.apk
.\build.ps1 -Moderno   # moderna, Android 9+        -> build-moderno\launcher.apk
```

## Firma

Estos archivos **no se suben al repo**. Hay que guardar una copia aparte: si se pierden, no se pueden publicar más actualizaciones.

| Archivo | Para qué |
|---|---|
| `jgx-launcher.jks` y `keystore.properties` | La clave propia y su contraseña. |
| `jgx-launcher.lineage` y `debug.keystore` | Permiten actualizar, en Android 9+, los launchers firmados con la clave vieja. |

La clave vieja (`debug.keystore`) era pública. En Android 9+ el cambio es automático (firma v3 con linaje). En Android 7 y 8 no existe ese
mecanismo: si la caja tiene un launcher firmado con otra clave, hay que exportar los ajustes, desinstalarlo una vez e instalar el nuevo.

## Publicar una versión

1. Subir `$versionCode` (+1) y `$versionName` (`X.Y.Z`) en `build.ps1`.
2. Escribir las novedades en `docs/novedades/vX.Y.Z.md`. Se muestran en el launcher antes de actualizar.
3. Commit y push.
4. `.\scripts\publicar.ps1`. Con `-Simular` revisa y compila sin publicar.

Necesita un token en la variable `GH_TK_LAUNCHER`, con acceso a este repo y el permiso **Contents: Read and write**. El script sube los dos APK
a una Release en borrador y la publica al final. No hay que cambiar los nombres de los APK: el launcher los busca así.

## Instalar por ADB

`.\install.ps1 <ip>` compila la variante que corresponde a la caja, la instala y la deja como inicio. Ver las opciones al principio del script.
