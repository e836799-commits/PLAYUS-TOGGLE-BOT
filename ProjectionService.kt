package com.amigos.togglebot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.view.WindowManager

/**
 * Captura la pantalla, busca el toggle y le dice a SwipeService que lo deslice.
 * Todos los números que se pueden ajustar están en el companion object.
 */
class ProjectionService : Service() {

    companion object {
        @Volatile var running = false
        const val ACTION_STOP = "com.amigos.togglebot.STOP"
        private const val CHANNEL = "togglebot"

        // ---- Ajustes (toca esto si va muy lento o falla) ----
        const val SCALE = 2          // la captura se reduce a 1/SCALE (más rápido)
        const val STABLE_MS = 30L    // tiempo que el toggle debe estar quieto antes de deslizar
        const val SWIPE_MS = 40L     // duración del deslizamiento
        const val GHOST_MS = 450L    // tras deslizar, ignora el toggle "ya hecho" este tiempo
        const val RETRY_MS = 140L    // si el toggle sigue igual, reintenta pasado este tiempo
        const val TOL_PX = 14        // tolerancia para decir "es el mismo toggle"
        const val POLL_MS = 6L       // cada cuánto se mira la pantalla
    }

    private var projection: MediaProjection? = null
    private var callback: MediaProjection.Callback? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    private var screenW = 0
    private var screenH = 0

    // estado del bot
    private var latest: Toggle? = null
    private var cand: Toggle? = null
    private var candSince = 0L
    private var lastSwipe: Toggle? = null
    private var lastSwipeAt = 0L
    private var lastTowardEnd = false

    private val loop = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                tick()
            } catch (e: Exception) {
                // se ignora un fotograma malo
            }
            handler?.postDelayed(this, POLL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY

        val code = intent?.getIntExtra("code", 0) ?: 0
        val data = readData(intent)
        if (code == 0 || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForegroundNow()
            startCapture(code, data)
        } catch (e: Exception) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun readData(intent: Intent?): Intent? {
        if (intent == null) return null
        return if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra("data", Intent::class.java)
        } else {
            intent.getParcelableExtra<Intent>("data")
        }
    }

    private fun startForegroundNow() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Toggle Bot", NotificationManager.IMPORTANCE_LOW)
        )
        val stopIntent = PendingIntent.getService(
            this, 0,
            Intent(this, ProjectionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("Toggle Bot activo")
            .setContentText("Busca toggles y los desliza. Toca para parar.")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(stopIntent)
            .addAction(Notification.Action.Builder(null, "Parar", stopIntent).build())
            .setOngoing(true)
            .build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    private fun startCapture(code: Int, data: Intent) {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val mp = mpm.getMediaProjection(code, data)
        projection = mp

        val t = HandlerThread("togglebot")
        t.start()
        thread = t
        val h = Handler(t.looper)
        handler = h

        val cb = object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }
        callback = cb
        mp.registerCallback(cb, h) // obligatorio en Android 14+ antes de crear el display

        val bounds = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        screenW = bounds.width()
        screenH = bounds.height()
        val cw = screenW / SCALE
        val ch = screenH / SCALE

        val ir = ImageReader.newInstance(cw, ch, PixelFormat.RGBA_8888, 2)
        reader = ir
        display = mp.createVirtualDisplay(
            "togglebot", cw, ch, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, ir.surface, null, h
        )
        running = true
        h.post(loop)
    }

    private fun tick() {
        val ir = reader ?: return
        val img = ir.acquireLatestImage()
        if (img != null) {
            try {
                val plane = img.planes[0]
                latest = ToggleDetector
                    .detect(plane.buffer, img.width, img.height, plane.rowStride, plane.pixelStride)
                    ?.scaled(SCALE)
            } finally {
                img.close()
            }
        }
        decide(latest, SystemClock.uptimeMillis())
    }

    private fun decide(t: Toggle?, now: Long) {
        if (t == null) {
            cand = null
            return
        }
        val c = cand
        if (c == null || !c.sameShape(t, TOL_PX) || !c.sameKnob(t, TOL_PX)) {
            cand = t
            candSince = now
            return
        }
        cand = t
        if (now - candSince < STABLE_MS) return
        if (SwipeService.busy) return
        if (SwipeService.instance == null) return

        // Bola al principio -> deslizar hacia el final, y al revés
        val towardEnd = t.knobFraction() < 0.5f

        val ls = lastSwipe
        if (ls != null && ls.sameShape(t, TOL_PX)) {
            // Mismo toggle con la bola en el lado de destino = ya está hecho, esperando al siguiente
            if (towardEnd != lastTowardEnd && now - lastSwipeAt < GHOST_MS) return
            // Mismo toggle sin moverse = el gesto falló, reintentar sin machacar
            if (now - lastSwipeAt < RETRY_MS) return
        }

        doSwipe(t, towardEnd)
        lastSwipe = t
        lastSwipeAt = now
        lastTowardEnd = towardEnd
        cand = null
    }

    private fun doSwipe(t: Toggle, towardEnd: Boolean) {
        val inst = SwipeService.instance ?: return
        val len = if (t.horizontal) t.x1 - t.x0 else t.y1 - t.y0
        val margin = (len * 0.08f).toInt()
        val sx: Int
        val sy: Int
        val ex: Int
        val ey: Int
        if (t.horizontal) {
            sy = (t.y0 + t.y1) / 2
            ey = sy
            sx = t.kx
            ex = if (towardEnd) t.x1 + margin else t.x0 - margin
        } else {
            sx = (t.x0 + t.x1) / 2
            ex = sx
            sy = t.ky
            ey = if (towardEnd) t.y1 + margin else t.y0 - margin
        }
        inst.swipe(
            sx.coerceIn(1, screenW - 2).toFloat(),
            sy.coerceIn(1, screenH - 2).toFloat(),
            ex.coerceIn(1, screenW - 2).toFloat(),
            ey.coerceIn(1, screenH - 2).toFloat(),
            SWIPE_MS
        )
    }

    override fun onDestroy() {
        running = false
        handler?.removeCallbacksAndMessages(null)
        display?.release()
        reader?.close()
        callback?.let { projection?.unregisterCallback(it) }
        projection?.stop()
        thread?.quitSafely()
        display = null; reader = null; projection = null; thread = null; handler = null
        super.onDestroy()
    }
}
