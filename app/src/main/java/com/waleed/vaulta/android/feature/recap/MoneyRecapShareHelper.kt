package com.waleed.vaulta.android.feature.recap

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.FileProvider
import com.waleed.vaulta.android.data.model.CurrencyItem
import com.waleed.vaulta.android.utils.Utils
import java.io.File
import java.io.FileOutputStream

/**
 * Renders the Slide 6 Vaulta Money Recap Persona Card as a crisp PNG bitmap and launches
 * Android ShareSheet via FileProvider (respecting Privacy Mode masking).
 */
object MoneyRecapShareHelper {

    fun createRecapCardBitmap(
        recap: MoneyRecapData,
        currency: CurrencyItem,
        hideExactAmounts: Boolean
    ): Bitmap {
        val width = 1080
        val height = 1440
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        val canvas = Canvas(bitmap)

        // Rich Dark Vaulta Gradient Background
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(
                    Color.parseColor("#081C18"),
                    Color.parseColor("#0E2A25"),
                    Color.parseColor("#111827")
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // Outer Accent Card Container
        val cardRect = RectF(64f, 80f, (width - 64).toFloat(), (height - 110).toFloat())
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#132D28")
        }
        canvas.drawRoundRect(cardRect, 48f, 48f, cardPaint)

        val accentInt = recap.persona.accentColorHex.toInt()
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = accentInt
            alpha = 180
        }
        canvas.drawRoundRect(cardRect, 48f, 48f, borderPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Header Brand + Period Label
        textPaint.color = Color.parseColor("#6EE7B7")
        textPaint.textSize = 30f
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("VAULTA MONEY RECAP", 120f, 165f, textPaint)

        textPaint.color = Color.parseColor("#CBD5E1")
        textPaint.textSize = 32f
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        canvas.drawText(recap.periodOption.label, 120f, 215f, textPaint)

        // Persona Pill Tag
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentInt
            alpha = 45
        }
        val pillRect = RectF(120f, 265f, 460f, 325f)
        canvas.drawRoundRect(pillRect, 30f, 30f, pillPaint)

        textPaint.color = accentInt
        textPaint.textSize = 26f
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(recap.persona.badgeTag, 152f, 305f, textPaint)

        // Persona Title
        textPaint.color = Color.WHITE
        textPaint.textSize = 68f
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(recap.persona.title, 120f, 420f, textPaint)

        // Persona Subtitle
        textPaint.color = Color.parseColor("#D1D5DB")
        textPaint.textSize = 30f
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        drawWrappedText(canvas, recap.persona.subtitle, 120f, 480f, (width - 240).toFloat(), 40f, textPaint)

        // Stats Tiles Grid (2x2)
        fun fmtVal(amount: Double): String {
            return if (hideExactAmounts) "${currency.symbol} ••••" else Utils.formatCurrency(amount, currency)
        }

        val savingsLabel = if (recap.totalIncome > 0.0) "${recap.savingsRatePercent.toInt()}% Saved" else "Cashflow Tracked"

        drawStatTile(canvas, 120f, 610f, 515f, 800f, "TOTAL INCOME", fmtVal(recap.totalIncome), "#10B981")
        drawStatTile(canvas, 545f, 610f, 960f, 800f, "TOTAL SPENT", fmtVal(recap.totalExpense), "#F43F5E")
        drawStatTile(canvas, 120f, 830f, 515f, 1020f, "SAVINGS RATE", savingsLabel, "#38BDF8")
        drawStatTile(canvas, 545f, 830f, 960f, 1020f, "TOP CATEGORY", recap.topCategoryName.take(16), "#F59E0B")

        // Highlights Strip
        val stripRect = RectF(120f, 1055f, 960f, 1225f)
        val stripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0B201C")
        }
        canvas.drawRoundRect(stripRect, 28f, 28f, stripPaint)

        textPaint.color = Color.parseColor("#94A3B8")
        textPaint.textSize = 24f
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("PEAK SPEND DAY & FAVORITE PAYEE", 155f, 1105f, textPaint)

        textPaint.color = Color.WHITE
        textPaint.textSize = 30f
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("${recap.peakDayOfWeek}  •  ${recap.topPayeeName} (${recap.topPayeeCount}x)", 155f, 1158f, textPaint)

        textPaint.color = Color.parseColor("#A7F3D0")
        textPaint.textSize = 24f
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        canvas.drawText("${recap.transactionCount} transactions • ${recap.squadInteractionCount} split/credit links", 155f, 1200f, textPaint)

        // Footer
        textPaint.color = Color.parseColor("#6EE7B7")
        textPaint.textSize = 24f
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("Tracked privately with Vaulta", 120f, (height - 55).toFloat(), textPaint)

        return bitmap
    }

    private fun drawStatTile(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        label: String,
        value: String,
        accentHex: String
    ) {
        val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0D2420")
        }
        canvas.drawRoundRect(RectF(left, top, right, bottom), 28f, 28f, tilePaint)

        val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(label, left + 28f, top + 58f, lp)

        val vp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(accentHex)
            textSize = 38f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(value, left + 28f, top + 128f, vp)
    }

    private fun drawWrappedText(
        canvas: Canvas,
        text: String,
        x: Float,
        startY: Float,
        maxWidth: Float,
        lineHeight: Float,
        paint: Paint
    ) {
        val words = text.split(" ")
        var line = ""
        var y = startY
        for (w in words) {
            val candidate = if (line.isEmpty()) w else "$line $w"
            if (paint.measureText(candidate) > maxWidth && line.isNotEmpty()) {
                canvas.drawText(line, x, y, paint)
                line = w
                y += lineHeight
            } else {
                line = candidate
            }
        }
        if (line.isNotEmpty()) {
            canvas.drawText(line, x, y, paint)
        }
    }

    fun shareRecapCardPng(
        context: Context,
        recap: MoneyRecapData,
        currency: CurrencyItem,
        hideExactAmounts: Boolean
    ) {
        var bitmap: Bitmap? = null
        try {
            bitmap = createRecapCardBitmap(recap, currency, hideExactAmounts)
            val exportDir = File(context.cacheDir, "exports").apply {
                if (!exists()) {
                    mkdirs()
                } else {
                    val cutoff = System.currentTimeMillis() - 86_400_000L
                    listFiles()?.forEach { f ->
                        if (f.isFile && f.lastModified() < cutoff) runCatching { f.delete() }
                    }
                }
            }
            val file = File(exportDir, "vaulta_recap_${System.currentTimeMillis()}.png")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bitmap.recycle()
            bitmap = null

            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "My Vaulta Money Recap — ${recap.periodOption.label}")
                putExtra(
                    Intent.EXTRA_TEXT,
                    "My Vaulta Money Recap (${recap.periodOption.label}): ${recap.persona.title} • Tracked with Vaulta."
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, "Share Money Recap Card")
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            bitmap?.let { if (!it.isRecycled) it.recycle() }
        }
    }
}
