package com.amigos.togglebot

import java.nio.ByteBuffer
import kotlin.math.abs

/** Un toggle detectado. Coordenadas en píxeles de la imagen analizada. */
class Toggle(
    val x0: Int, val y0: Int, val x1: Int, val y1: Int, // caja del relleno turquesa
    val kx: Int, val ky: Int                             // centro de la bola blanca
) {
    val horizontal: Boolean get() = (x1 - x0) > (y1 - y0)

    /** 0 = bola al principio (izquierda/arriba), 1 = bola al final (derecha/abajo). */
    fun knobFraction(): Float =
        if (horizontal) (kx - x0).toFloat() / (x1 - x0) else (ky - y0).toFloat() / (y1 - y0)

    fun scaled(f: Int) = Toggle(x0 * f, y0 * f, x1 * f, y1 * f, kx * f, ky * f)

    fun sameShape(o: Toggle, tol: Int) =
        abs(x0 - o.x0) <= tol && abs(y0 - o.y0) <= tol && abs(x1 - o.x1) <= tol && abs(y1 - o.y1) <= tol

    fun sameKnob(o: Toggle, tol: Int) = abs(kx - o.kx) <= tol && abs(ky - o.ky) <= tol
}

/**
 * Busca el toggle: la mayor zona turquesa (72,220,196) de la pantalla, con forma de pastilla.
 * Dentro de esa caja localiza la bola blanca para saber desde dónde y hacia dónde deslizar.
 */
object ToggleDetector {
    private const val S = 2 // se mira 1 píxel de cada 2 (la imagen ya llega reducida)

    private var mask = BooleanArray(0)
    private var visited = BooleanArray(0)
    private var stack = IntArray(0)

    private fun isTeal(r: Int, g: Int, b: Int) =
        g > 140 && r < 130 && g - r > 80 && b - r > 60 && abs(g - b) < 60

    fun detect(buf: ByteBuffer, w: Int, h: Int, rowStride: Int, pixelStride: Int): Toggle? {
        val gw = w / S
        val gh = h / S
        if (mask.size != gw * gh) {
            mask = BooleanArray(gw * gh)
            visited = BooleanArray(gw * gh)
            stack = IntArray(gw * gh)
        } else {
            mask.fill(false)
            visited.fill(false)
        }

        // Se ignora la parte de arriba (avatares y barra de tiempo) y la de abajo.
        val gy0 = (gh * 0.27f).toInt()
        val gy1 = (gh * 0.93f).toInt()
        for (gy in gy0 until gy1) {
            val row = gy * S * rowStride
            for (gx in 0 until gw) {
                val o = row + gx * S * pixelStride
                val r = buf.get(o).toInt() and 0xFF
                val g = buf.get(o + 1).toInt() and 0xFF
                val b = buf.get(o + 2).toInt() and 0xFF
                if (isTeal(r, g, b)) mask[gy * gw + gx] = true
            }
        }

        // Componente conectada más grande (descarta marcas de agua, partículas, etc.)
        var bestN = 0
        var bx0 = 0; var by0 = 0; var bx1 = 0; var by1 = 0
        for (start in mask.indices) {
            if (!mask[start] || visited[start]) continue
            var sp = 0
            stack[sp++] = start
            visited[start] = true
            var n = 0
            var minX = gw; var maxX = -1; var minY = gh; var maxY = -1
            while (sp > 0) {
                val cur = stack[--sp]
                val cx = cur % gw
                val cy = cur / gw
                n++
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy
                if (cx > 0 && mask[cur - 1] && !visited[cur - 1]) { visited[cur - 1] = true; stack[sp++] = cur - 1 }
                if (cx < gw - 1 && mask[cur + 1] && !visited[cur + 1]) { visited[cur + 1] = true; stack[sp++] = cur + 1 }
                if (cy > 0 && mask[cur - gw] && !visited[cur - gw]) { visited[cur - gw] = true; stack[sp++] = cur - gw }
                if (cy < gh - 1 && mask[cur + gw] && !visited[cur + gw]) { visited[cur + gw] = true; stack[sp++] = cur + gw }
            }
            if (n > bestN) {
                bestN = n; bx0 = minX; by0 = minY; bx1 = maxX; by1 = maxY
            }
        }
        if (bestN < 30) return null

        val bw = bx1 - bx0 + 1
        val bh = by1 - by0 + 1
        val ratio = maxOf(bw, bh).toFloat() / minOf(bw, bh)
        val fill = bestN.toFloat() / (bw * bh)
        if (ratio < 1.4f || ratio > 2.8f) return null
        if (fill < 0.4f) return null
        if (maxOf(bw, bh) * S < w * 0.12f) return null

        // Centro de la bola blanca dentro de la caja
        var sx = 0L; var sy = 0L; var cnt = 0
        for (gy in by0..by1) {
            val row = gy * S * rowStride
            for (gx in bx0..bx1) {
                val o = row + gx * S * pixelStride
                val r = buf.get(o).toInt() and 0xFF
                val g = buf.get(o + 1).toInt() and 0xFF
                val b = buf.get(o + 2).toInt() and 0xFF
                if (r > 235 && g > 235 && b > 235) { sx += gx; sy += gy; cnt++ }
            }
        }
        if (cnt < 4) return null
        val kx = ((sx.toFloat() / cnt + 0.5f) * S).toInt()
        val ky = ((sy.toFloat() / cnt + 0.5f) * S).toInt()
        return Toggle(bx0 * S, by0 * S, (bx1 + 1) * S, (by1 + 1) * S, kx, ky)
    }
}
