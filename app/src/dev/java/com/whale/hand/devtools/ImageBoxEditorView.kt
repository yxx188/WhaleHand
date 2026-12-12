package com.whale.hand.devtools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

class ImageBoxEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var bitmap: Bitmap? = null
    private val boxes = ArrayList<BoxDraft>()
    private val imgRect = RectF()

    private var drawing = false
    private var startX = 0f
    private var startY = 0f
    private var curX = 0f
    private var curY = 0f

    var onBoxDrawn: ((RectF) -> Unit)? = null

    var onBoxTapped: ((Int) -> Unit)? = null

    var selectedIndex: Int = -1
        set(v) {
            field = v
            invalidate()
        }

    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.parseColor("#00E5FF")
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3300E5FF")
    }
    private val selectedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        color = Color.parseColor("#FFD54F")
    }
    private val selectedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#33FFD54F")
    }
    private val previewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.parseColor("#FFD54F")
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 34f
        typeface = Typeface.DEFAULT_BOLD
        setShadowLayer(4f, 2f, 2f, Color.BLACK)
    }

    fun setImage(bmp: Bitmap?) {
        bitmap = bmp
        boxes.clear()
        selectedIndex = -1
        computeImgRect()
        invalidate()
    }

    fun clearAll() {
        setImage(null)
    }

    fun setBoxes(list: List<BoxDraft>) {
        boxes.clear()
        boxes.addAll(list)
        selectedIndex = -1
        invalidate()
    }

    fun clearBoxes() {
        boxes.clear()
        selectedIndex = -1
        invalidate()
    }

    fun boxes(): List<BoxDraft> = boxes

    fun addBox(
        rel: RectF,
        label: String,
        kind: String,
        target: String,
        note: String = "",
        dynamic: Boolean = false,
        desc: String = ""
    ) {
        boxes.add(BoxDraft(rel, label, kind, target, note, dynamic, desc))
        invalidate()
    }

    fun removeBox(index: Int) {
        if (index in boxes.indices) {
            boxes.removeAt(index)
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeImgRect()
    }

    private fun computeImgRect() {
        val bmp = bitmap ?: return
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f) return
        val scale = min(vw / bmp.width, vh / bmp.height)
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        imgRect.set((vw - dw) / 2f, (vh - dh) / 2f, (vw + dw) / 2f, (vh + dh) / 2f)
    }

    private fun hitTest(x: Float, y: Float): Int {
        for (i in boxes.indices.reversed()) {
            val b = boxes[i]
            val r = RectF(
                imgRect.left + b.rel.left * imgRect.width(),
                imgRect.top + b.rel.top * imgRect.height(),
                imgRect.left + b.rel.right * imgRect.width(),
                imgRect.top + b.rel.bottom * imgRect.height()
            )
            if (r.contains(x, y)) return i
        }
        return -1
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        if (imgRect.isEmpty) computeImgRect()
        canvas.drawBitmap(bmp, null, imgRect, imagePaint)

        for ((i, b) in boxes.withIndex()) {
            val r = RectF(
                imgRect.left + b.rel.left * imgRect.width(),
                imgRect.top + b.rel.top * imgRect.height(),
                imgRect.left + b.rel.right * imgRect.width(),
                imgRect.top + b.rel.bottom * imgRect.height()
            )
            val selected = i == selectedIndex
            canvas.drawRect(r, if (selected) selectedFillPaint else fillPaint)
            canvas.drawRect(r, if (selected) selectedPaint else boxPaint)
            canvas.drawText((i + 1).toString() + ". " + b.label, r.left + 6f, r.top + 36f, labelPaint)
        }

        if (drawing) {
            val r = RectF(min(startX, curX), min(startY, curY), max(startX, curX), max(startY, curY))
            canvas.drawRect(r, previewPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = hitTest(event.x, event.y)
                if (hit >= 0) {
                    selectedIndex = hit
                    onBoxTapped?.invoke(hit)
                    return true
                }
                selectedIndex = -1
                drawing = true
                startX = event.x
                startY = event.y
                curX = startX
                curY = startY
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                curX = event.x
                curY = event.y
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                drawing = false
                val l = min(startX, curX)
                val t = min(startY, curY)
                val r = max(startX, curX)
                val b = max(startY, curY)
                if (r - l > 24f && b - t > 24f && imgRect.contains(l, t) && imgRect.contains(r, b)) {
                    val rel = RectF(
                        (l - imgRect.left) / imgRect.width(),
                        (t - imgRect.top) / imgRect.height(),
                        (r - imgRect.left) / imgRect.width(),
                        (b - imgRect.top) / imgRect.height()
                    )
                    onBoxDrawn?.invoke(rel)
                }
                invalidate()
                return true
            }
        }
        return true
    }
}