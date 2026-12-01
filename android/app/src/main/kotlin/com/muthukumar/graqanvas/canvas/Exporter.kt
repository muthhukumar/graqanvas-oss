package com.muthukumar.graqanvas.canvas

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import com.muthukumar.graqanvas.design.CairnColors
import com.muthukumar.graqanvas.design.cardFill
import com.muthukumar.graqanvas.design.contour
import com.muthukumar.graqanvas.domain.Card
import com.muthukumar.graqanvas.domain.Graph
import com.muthukumar.graqanvas.domain.Kind
import com.muthukumar.graqanvas.domain.Role
import com.muthukumar.graqanvas.domain.arrowHead
import com.muthukumar.graqanvas.domain.edgeCurve
import com.muthukumar.graqanvas.domain.union
import java.io.File
import java.time.LocalDate
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Exports. The PNG (and the vector PDF) is drawn with android.graphics on an offscreen bitmap (Compose can't capture
 * cards that are off screen), using the same edge geometry and colours as the live canvas.
 */
object Exporter {
    private const val PAD = 56f

    /** Pixels per canvas unit we aim for: sharper than a phone screen, so a zoomed-in crop still reads. */
    private const val TARGET_SCALE = 4f
    /** Largest bitmap side; above this many gallery and chat apps refuse or mangle the image. */
    private const val MAX_SIDE = 16_384f
    private const val MAX_PIXELS = 120_000_000f

    fun renderPng(context: Context, graph: Graph, sizeOf: (Card) -> androidx.compose.ui.geometry.Size, c: CairnColors, hubId: String? = null): File {
        val b = bounds(graph, sizeOf)
        // As sharp as memory allows: the bitmap may use about half of the free heap (4 bytes a pixel).
        val rt = Runtime.getRuntime()
        val free = (rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())).toFloat()
        val budget = min(MAX_PIXELS, free * 0.5f / 4f)
        val k = min(TARGET_SCALE, min(sqrt(budget / (b.width * b.height)), MAX_SIDE / max(b.width, b.height)))
        val bmp = Bitmap.createBitmap((b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(k, k)
        draw(canvas, graph, sizeOf, c, b, hubId)
        val file = exportFile(context, "canvas-${LocalDate.now()}.png")
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
    }

    /** Vector PDF of the map: one page sized to the content, sharp at any zoom however big the map is. */
    fun renderPdf(context: Context, graph: Graph, sizeOf: (Card) -> androidx.compose.ui.geometry.Size, c: CairnColors, hubId: String? = null): File {
        val b = bounds(graph, sizeOf)
        // PDF viewers cap a page at 200 inches (14,400 pt); shrink only past that, vectors stay crisp.
        val k = min(1f, 14_400f / max(b.width, b.height))
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder((b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), 1).create())
        page.canvas.scale(k, k)
        draw(page.canvas, graph, sizeOf, c, b, hubId)
        doc.finishPage(page)
        val file = exportFile(context, "canvas-${LocalDate.now()}.pdf")
        try { file.outputStream().use { doc.writeTo(it) } } finally { doc.close() }
        return file
    }

    private fun bounds(graph: Graph, sizeOf: (Card) -> androidx.compose.ui.geometry.Size): Rect =
        graph.cards.values.map { Rect(it.x, it.y, it.x + sizeOf(it).width, it.y + sizeOf(it).height) }.reduce { a, r -> a.union(r) }.inflate(PAD)

    /** Draws the map in canvas units with [b]'s top-left at the origin; the caller sets the scale. */
    private fun draw(canvas: Canvas, graph: Graph, sizeOf: (Card) -> androidx.compose.ui.geometry.Size, c: CairnColors, b: Rect, hubId: String?) {
        val rects = graph.cards.values.associate { it.id to Rect(it.x, it.y, it.x + sizeOf(it).width, it.y + sizeOf(it).height) }
        canvas.drawColor(c.bg.toArgb())
        canvas.translate(-b.left, -b.top)

        // Topography
        val topo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = c.topo.toArgb() }
        val spacing = 64f
        for (i in floor((b.top - 80) / spacing).toInt()..floor((b.bottom + 80) / spacing).toInt()) {
            val p = Path()
            var x = b.left - 12f
            p.moveTo(x, i * spacing + contour(x, i))
            while (x < b.right + 12f) { x += 12f; p.lineTo(x, i * spacing + contour(x, i)) }
            topo.strokeWidth = if (Math.floorMod(i, 4) == 0) 1.5f else 1f
            canvas.drawPath(p, topo)
        }

        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f }

        // Connections: styled by kind, thicker with weight; labels ride the middle.
        val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val tagText = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textSize = 10f; typeface = Typeface.SANS_SERIF; color = c.ink2.toArgb() }
        for (e in graph.liveEdges) {
            val curve = edgeCurve(rects.getValue(e.from), rects.getValue(e.to))
            val col = when (e.kind) { Kind.Supports -> c.lichen; Kind.Conflicts -> c.amber; else -> c.ink3 }.toArgb()
            edgePaint.color = col; headPaint.color = col
            edgePaint.strokeWidth = 1.5f * (0.8f + 0.55f * (e.weight - 1))
            edgePaint.pathEffect = when (e.kind) {
                Kind.Conflicts -> android.graphics.DashPathEffect(floatArrayOf(7f, 5f), 0f)
                Kind.Associates -> android.graphics.DashPathEffect(floatArrayOf(0.1f, 5f), 0f)
                else -> null
            }
            canvas.drawPath(Path().apply {
                moveTo(curve.start.x, curve.start.y)
                cubicTo(curve.c1.x, curve.c1.y, curve.c2.x, curve.c2.y, curve.end.x, curve.end.y)
            }, edgePaint)
            edgePaint.pathEffect = null
            val k = 1f + 0.25f * (e.weight - 1)
            val d = curve.endDirection()
            when (e.kind) {
                Kind.Conflicts -> {
                    val half = 5f + 1.2f * e.weight
                    canvas.drawLine(curve.end.x - d.y * half, curve.end.y + d.x * half, curve.end.x + d.y * half, curve.end.y - d.x * half, edgePaint)
                }
                Kind.Supports -> canvas.drawCircle(curve.end.x - d.x * 4.5f * k, curve.end.y - d.y * 4.5f * k, 4.5f * k, edgePaint)
                Kind.Flows -> {
                    val h = arrowHead(curve, 9f * k, 4.5f * k)
                    canvas.drawPath(Path().apply { moveTo(h[0].x, h[0].y); lineTo(h[1].x, h[1].y); lineTo(h[2].x, h[2].y); close() }, headPaint)
                }
                Kind.Associates -> {}
            }
            e.label?.let { tag ->
                val m = curve.point(0.5f); val w = tagText.measureText(tag) + 12f
                val pill = RectF(m.x - w / 2, m.y - 8f, m.x + w / 2, m.y + 8f)
                fill.color = c.surface2.toArgb(); canvas.drawRoundRect(pill, 8f, 8f, fill)
                stroke.color = col; canvas.drawRoundRect(pill, 8f, 8f, stroke)
                canvas.drawText(tag, m.x - w / 2 + 6f, m.y + 3.5f, tagText)
            }
        }

        // Cards
        val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textSize = 14.5f; typeface = Typeface.SANS_SERIF; color = c.ink.toArgb() }
        for (card in graph.cards.values.sortedBy { it.createdAt }) {
            val r = rects.getValue(card.id)
            val (bg, border) = c.cardFill(card.color)
            val rf = RectF(r.left, r.top, r.right, r.bottom)
            val hub = card.id == hubId // the card this level lives in: outlined and dashed, as on screen
            fill.color = if (hub) c.bg.toArgb() else bg.toArgb(); canvas.drawRoundRect(rf, 12f, 12f, fill)
            stroke.color = if (hub) c.ink3.toArgb() else border.toArgb()
            if (hub) stroke.pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f, 4f), 0f)
            canvas.drawRoundRect(rf, 12f, 12f, stroke)
            stroke.pathEffect = null
            val width = (r.width - 28f).toInt().coerceAtLeast(1)
            val glyph = when { hub -> "↑ "; card.role == Role.Note -> ""; card.role == Role.Action -> if (card.done) "☑ " else "☐ "; else -> card.role.glyph + " " }
            val body = glyph + if (hub) card.text.lineSequence().firstOrNull().orEmpty() else card.text
            val layout = StaticLayout.Builder.obtain(body, 0, body.length, text, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(22f - 14.5f * 1.17f, 1f).setIncludePad(false).build()
            canvas.save()
            canvas.translate(r.left + 14f, r.top + (r.height - layout.height) / 2f)
            layout.draw(canvas)
            canvas.restore()
        }
    }

    fun writeText(context: Context, name: String, content: String): File =
        exportFile(context, name).apply { writeText(content) }

    private fun exportFile(context: Context, name: String): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // only ever keep the latest export
        return File(dir, name)
    }

    fun share(context: Context, file: File, mime: String, title: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, title))
    }

    fun shareText(context: Context, text: String, title: String) {
        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
        context.startActivity(Intent.createChooser(send, title))
    }
}
