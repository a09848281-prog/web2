package jp.a09848281.networkmapper

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.ceil

class NetworkMapView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8AA3B8.toInt()
        strokeWidth = 2.2f * density
        style = Paint.Style.STROKE
    }
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF5F8FC.toInt()
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFD7E1EA.toInt()
        strokeWidth = density
        style = Paint.Style.STROKE
    }
    private val rootPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE7F1FF.toInt()
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF172B3A.toInt()
        textSize = 13f * density
        typeface = android.graphics.Typeface.create(
            "sans-serif-medium",
            android.graphics.Typeface.NORMAL
        )
    }
    private val secondaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF617386.toInt()
        textSize = 11f * density
    }

    private var gateway = "ルーター / ゲートウェイ"
    private var devices: List<NetworkDevice> = emptyList()
    private var columns = 1

    fun submit(gatewayAddress: String, newDevices: List<NetworkDevice>) {
        gateway = gatewayAddress
        devices = newDevices.filterNot { it.isGateway }
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val measuredWidth = MeasureSpec.getSize(widthMeasureSpec)
            .coerceAtLeast((300 * density).toInt())
        columns = when {
            measuredWidth >= (780 * density) -> 3
            measuredWidth >= (520 * density) -> 2
            else -> 1
        }
        val rows = ceil(devices.size.toDouble() / columns.coerceAtLeast(1)).toInt()
        val height = (178 + rows * 112).coerceAtLeast(300) * density
        setMeasuredDimension(measuredWidth, resolveSize(height.toInt(), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val canvasWidth = width.toFloat()
        val rootWidth = minOf(canvasWidth - 40f * density, 300f * density)
        val rootLeft = (canvasWidth - rootWidth) / 2f
        val root = RectF(rootLeft, 16f * density, rootLeft + rootWidth, 78f * density)

        canvas.drawRoundRect(root, 14f * density, 14f * density, rootPaint)
        canvas.drawRoundRect(root, 14f * density, 14f * density, borderPaint)
        textPaint.textSize = 14f * density
        canvas.drawText("ROUTER / GATEWAY", root.left + 14f * density, root.top + 25f * density, textPaint)
        secondaryPaint.textSize = 11f * density
        canvas.drawText(gateway, root.left + 14f * density, root.top + 47f * density, secondaryPaint)

        if (devices.isEmpty()) {
            canvas.drawText("探索された端末はまだありません", 18f * density, 126f * density, secondaryPaint)
            return
        }

        val padding = 12f * density
        val gap = 10f * density
        val cardWidth = (canvasWidth - padding * 2 - gap * (columns - 1)) / columns
        val rowTop = 150f * density
        val branchY = 124f * density
        val centers = devices.indices.map { index ->
            val column = index % columns
            padding + column * (cardWidth + gap) + cardWidth / 2f
        }

        canvas.drawLine(canvasWidth / 2f, root.bottom, canvasWidth / 2f, branchY, linePaint)
        canvas.drawLine(
            centers.minOrNull() ?: canvasWidth / 2f,
            branchY,
            centers.maxOrNull() ?: canvasWidth / 2f,
            branchY,
            linePaint
        )

        devices.forEachIndexed { index, device ->
            val column = index % columns
            val row = index / columns
            val left = padding + column * (cardWidth + gap)
            val top = rowTop + row * 112f * density
            val rect = RectF(left, top, left + cardWidth, top + 88f * density)
            canvas.drawLine(rect.centerX(), branchY, rect.centerX(), rect.top, linePaint)
            canvas.drawRoundRect(rect, 12f * density, 12f * density, cardPaint)
            canvas.drawRoundRect(rect, 12f * density, 12f * density, borderPaint)

            textPaint.textSize = 12f * density
            val title = (device.displayName.takeIf { it != "機器名不明" } ?: device.deviceType).take(22)
            canvas.drawText(title, rect.left + 10f * density, rect.top + 22f * density, textPaint)
            secondaryPaint.textSize = 10.5f * density
            canvas.drawText(device.ipAddress, rect.left + 10f * density, rect.top + 43f * density, secondaryPaint)
            canvas.drawText(device.deviceType.take(24), rect.left + 10f * density, rect.top + 63f * density, secondaryPaint)
        }
    }
}
