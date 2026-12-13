# Toggle Bot

App Android que ve la pantalla, detecta el toggle turquesa del juego (horizontal o vertical)
y lo desliza sola, uno tras otro, lo más rápido posible.

## Cómo funciona

1. **Captura de pantalla** (MediaProjection) a media resolución, ~60 fps.
2. **Detección**: busca la mayor mancha turquesa (RGB ≈ 72,220,196) con forma de pastilla,
   ignorando la zona de arriba (avatares y barra) y marcas de agua. Dentro de la pastilla
   busca la bola blanca para saber en qué extremo está.
3. **Deslizar** (servicio de accesibilidad): swipe desde la bola hasta el extremo contrario
   (40 ms). Espera a que el toggle esté quieto ~30 ms para no pillarlo mientras aparece.
4. Ignora el toggle "ya hecho" que queda un instante en pantalla y reintenta si un gesto falla.

El algoritmo de detección se probó con la grabación de pantalla que pasaste: encuentra
el toggle y la bola en todos los fotogramas.

## Subir a GitHub y generar la APK (sin instalar nada)

1. Crea un repositorio nuevo en https://github.com/new (ej. `toggle-bot`).
2. Sube **todo el contenido de esta carpeta** (incluida la carpeta oculta `.github`).
   - Desde el móvil/web: *Add file → Upload files* y arrastra todo. Si no te deja subir
     carpetas ocultas, crea el archivo `.github/workflows/build-apk.yml` a mano con
     *Add file → Create new file* y pega su contenido.
   - Desde terminal:
     ```
     git init
     git add .
     git commit -m "Toggle Bot"
     git branch -M main
     git remote add origin https://github.com/TU_USUARIO/toggle-bot.git
     git push -u origin main
     ```
3. Ve a la pestaña **Actions**. Verás el workflow **Build APK** ejecutándose (tarda ~3-5 min).
   Si no arranca solo: *Build APK → Run workflow*.
4. Cuando salga el ✅, entra en esa ejecución y abajo, en **Artifacts**, descarga
   **toggle-bot-apk** (es un zip con `app-debug.apk` dentro).
5. Pasa el `.apk` al móvil, ábrelo e instálalo (permite "instalar apps desconocidas" si lo pide).

### Alternativa: Android Studio
Abre la carpeta como proyecto → *Build → Build Bundle(s) / APK(s) → Build APK(s)*.
El archivo queda en `app/build/outputs/apk/debug/app-debug.apk`.

## Uso en el móvil

1. Abre **Toggle Bot** → *1. Abrir ajustes de accesibilidad* → *Apps instaladas* →
   **Toggle Bot (deslizar)** → activar.
   - Si Android 13+ dice **"Ajuste restringido"**: Ajustes → Apps → Toggle Bot → ⋮ (arriba a la
     derecha) → **Permitir ajustes restringidos**, y vuelve a intentarlo.
2. Vuelve a la app → *2. Iniciar bot* → en el aviso de captura elige **"Toda la pantalla"**
   (no "una sola app") → *Empezar ahora*.
3. Abre el juego y pulsa Start. El bot desliza solo.
4. Para parar: botón **Parar** de la app o **Parar** en la notificación.

## Si algo no va fino (ajustes)

Están al principio de `ProjectionService.kt`:

| Ajuste | Qué hace | Si... |
|---|---|---|
| `STABLE_MS` (30) | espera a que el toggle esté quieto | se pierde toggles → baja a 15; desliza mal mientras aparece → sube a 50 |
| `SWIPE_MS` (40) | duración del gesto | el juego no lo reconoce → sube a 60-80 |
| `GHOST_MS` (450) | ignora el toggle recién hecho | desliza dos veces el mismo → sube; se salta toggles → baja |
| `RETRY_MS` (140) | reintento si falló | |

Color del toggle: función `isTeal` en `ToggleDetector.kt`.

## Notas

- La captura de pantalla se ve negra en apps con protección (FLAG_SECURE); no es el caso del juego de la foto.
- El bot actúa sobre cualquier pastilla turquesa que vea; ciérralo cuando no estés jugando.
