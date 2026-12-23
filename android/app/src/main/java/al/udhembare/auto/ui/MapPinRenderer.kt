package al.udhembare.auto.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.ceil

/**
 * Renders crisp, high-DPI Android Canvas bitmaps for MapLibre SymbolLayer iconImage pins.
 * Bypasses OpenFreeMap missing-font 404s and GPU CircleLayer quirks across Android phones & head units.
 */
object MapPinRenderer {
    fun numberedPin(label: String, fillHex: String, sizeDp: Float = 30f, density: Float = 2.5f): Bitmap {
        val px = ceil(sizeDp * density).toInt().coerceAtLeast(36)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = px / 2f
        val cy = px / 2f
        val r = px * 0.39f

        // Soft drop shadow
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(95, 0, 0, 0)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy + density * 1.1f, r + density * 0.8f, shadowPaint)

        // White crisp ring
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, r + density * 1.8f, strokePaint)

        // Inner tier fill
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = runCatching { Color.parseColor(fillHex) }.getOrDefault(Color.parseColor("#0758D6"))
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, r, fillPaint)

        // Centered bold text
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = when {
                label.length >= 3 -> px * 0.28f
                label.length == 2 -> px * 0.34f
                else -> px * 0.40f
            }
        }
        val textY = cy - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(label, cx, textY, textPaint)
        return bmp
    }

    fun waypointPin(label: String, ringHex: String = "#38BDF8", fillHex: String = "#0F2540", density: Float = 2.5f): Bitmap {
        val px = ceil(38f * density).toInt().coerceAtLeast(52)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = px / 2f
        val cy = px / 2f
        val r = px * 0.38f

        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 0, 0, 0)
        }
        canvas.drawCircle(cx, cy + density * 1.4f, r + density * 2.2f, shadow)

        val outerRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = runCatching { Color.parseColor(ringHex) }.getOrDefault(Color.WHITE)
        }
        canvas.drawCircle(cx, cy, r + density * 2.6f, outerRing)

        val whiteRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawCircle(cx, cy, r + density * 1.2f, whiteRing)

        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = runCatching { Color.parseColor(fillHex) }.getOrDefault(Color.parseColor("#0F2540"))
        }
        canvas.drawCircle(cx, cy, r, fill)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = if (label.length >= 3) px * 0.25f else px * 0.32f
        }
        val textY = cy - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(label, cx, textY, textPaint)
        return bmp
    }

    fun weatherPill(text: String, bgHex: String, borderHex: String, density: Float = 2.5f): Bitmap {
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F2540")
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = 10.5f * density
        }
        val padX = 7f * density
        val padY = 4f * density
        val w = ceil(textPaint.measureText(text) + padX * 2f).toInt().coerceAtLeast(36)
        val h = ceil(textPaint.fontSpacing + padY * 2f).toInt().coerceAtLeast(24)
        val stroke = 1.6f * density
        val bmp = Bitmap.createBitmap(w + 4, h + 4, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val rect = RectF(stroke + 1f, stroke + 1f, w - stroke + 2f, h - stroke + 2f)
        val radius = rect.height() / 2f

        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = runCatching { Color.parseColor(bgHex) }.getOrDefault(Color.WHITE)
            style = Paint.Style.FILL
        }
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = runCatching { Color.parseColor(borderHex) }.getOrDefault(Color.parseColor("#0758D6"))
            style = Paint.Style.STROKE
            strokeWidth = stroke
        }
        canvas.drawRoundRect(rect, radius, radius, bg)
        canvas.drawRoundRect(rect, radius, radius, border)
        val ty = rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(text, rect.centerX(), ty, textPaint.apply { textAlign = Paint.Align.CENTER })
        return bmp
    }
}
