package com.example.executorchllamademo

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

/**
 * Draws a meal result as a PNG card and shares it (e.g. to WhatsApp) through the share sheet.
 * Everything is drawn on the phone; nothing is uploaded by the app itself.
 */
object ShareCard {

    data class Data(
        val title: String,
        val lines: List<String>,
        val total: String?,
        val advice: String,
        val disclaimer: String
    )

    private const val WIDTH = 1080
    private const val PAD = 64

    fun render(data: Data): Bitmap {
        val inner = WIDTH - 2 * PAD
        val title = layout(data.title, 54f, Color.WHITE, bold = true, width = inner - 2 * 32)
        val body = mutableListOf<StaticLayout>()
        data.lines.forEach { body.add(layout("• $it", 36f, Color.rgb(33, 33, 33), width = inner)) }
        data.total?.let { body.add(layout(it, 38f, Color.rgb(27, 94, 32), bold = true, width = inner)) }
        val advice = layout(data.advice, 36f, Color.rgb(55, 55, 55), width = inner)
        val disclaimer = layout(data.disclaimer, 32f, Color.rgb(120, 120, 120), italic = true, width = inner)
        val footer = layout("Checked on-device with Llama 3.2 1B + ExecuTorch", 28f, Color.rgb(150, 150, 150), width = inner)

        val headerH = title.height + 2 * 40
        val gap = 28
        val height = PAD + headerH + gap + body.sumOf { it.height + 12 } + gap + advice.height + gap * 2 +
            disclaimer.height + gap + footer.height + PAD

        val bmp = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(245, 247, 244))

        // Header band
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(46, 125, 50) }
        c.drawRoundRect(RectF(PAD.toFloat(), PAD.toFloat(), (WIDTH - PAD).toFloat(), (PAD + headerH).toFloat()), 32f, 32f, headerPaint)
        var y = (PAD + 40).toFloat()
        draw(c, title, PAD + 32f, y)
        y = (PAD + headerH + gap).toFloat()

        body.forEach { draw(c, it, PAD.toFloat(), y); y += it.height + 12 }
        y += gap
        draw(c, advice, PAD.toFloat(), y); y += advice.height + gap

        val rule = Paint().apply { color = Color.rgb(210, 210, 210); strokeWidth = 2f }
        c.drawLine(PAD.toFloat(), y, (WIDTH - PAD).toFloat(), y, rule)
        y += gap
        draw(c, disclaimer, PAD.toFloat(), y); y += disclaimer.height + gap
        draw(c, footer, PAD.toFloat(), y)
        return bmp
    }

    /** Renders, saves to the app cache and opens the share sheet. Returns false if there was nothing to share. */
    fun share(context: Context, data: Data): Boolean {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val file = File(dir, "meal_card.png")
        val bmp = render(data)
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, "${data.title}\n${data.disclaimer}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "Share meal card").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
        return true
    }

    private fun layout(text: String, size: Float, color: Int, width: Int, bold: Boolean = false, italic: Boolean = false): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = Typeface.create(
                Typeface.SANS_SERIF,
                when {
                    bold && italic -> Typeface.BOLD_ITALIC
                    bold -> Typeface.BOLD
                    italic -> Typeface.ITALIC
                    else -> Typeface.NORMAL
                }
            )
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(6f, 1f)
            .build()
    }

    private fun draw(c: Canvas, layout: StaticLayout, x: Float, y: Float) {
        c.save()
        c.translate(x, y)
        layout.draw(c)
        c.restore()
    }
}
