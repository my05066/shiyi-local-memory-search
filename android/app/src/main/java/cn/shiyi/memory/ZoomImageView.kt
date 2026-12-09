package cn.shiyi.memory

import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView

class ZoomImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : ImageView(context, attrs, defStyleAttr) {
    private val transform = Matrix()
    private val bounds = RectF()
    private var fittedDrawable: Drawable? = null
    private var zoom = 1f
    private var hadMultiplePointers = false

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (fittedDrawable == null) return false
            val next = (zoom * detector.scaleFactor).coerceIn(1f, 5f)
            if (next == 1f) {
                fitImage()
            } else {
                val factor = next / zoom
                transform.postScale(factor, factor, previousFocusX, previousFocusY)
                transform.postTranslate(
                    detector.focusX - previousFocusX,
                    detector.focusY - previousFocusY,
                )
                zoom = next
                constrainImage()
            }
            previousFocusX = detector.focusX
            previousFocusY = detector.focusY
            return true
        }

        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            previousFocusX = detector.focusX
            previousFocusY = detector.focusY
            return fittedDrawable != null
        }
    }).apply {
        isQuickScaleEnabled = false
        isStylusScaleEnabled = false
    }
    private var previousFocusX = 0f
    private var previousFocusY = 0f

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapConfirmed(e: MotionEvent) = performClick()

        override fun onDoubleTap(e: MotionEvent): Boolean {
            fitImage()
            return true
        }

        override fun onScroll(
            e1: MotionEvent?,
            e2: MotionEvent,
            distanceX: Float,
            distanceY: Float,
        ): Boolean {
            if (hadMultiplePointers || zoom <= 1f) return false
            transform.postTranslate(-distanceX, -distanceY)
            constrainImage()
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fitImage()
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        if (fittedDrawable !== drawable) fitImage()
        super.onDraw(canvas)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (drawable == null) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> hadMultiplePointers = false
            MotionEvent.ACTION_POINTER_DOWN -> hadMultiplePointers = true
        }
        pinch.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun fitImage() {
        fittedDrawable = drawable
        zoom = 1f
        transform.reset()
        val image = drawable
        if (image != null && image.intrinsicWidth > 0 && image.intrinsicHeight > 0 && width > 0 && height > 0) {
            bounds.set(0f, 0f, image.intrinsicWidth.toFloat(), image.intrinsicHeight.toFloat())
            transform.setRectToRect(bounds, RectF(0f, 0f, width.toFloat(), height.toFloat()), Matrix.ScaleToFit.CENTER)
        }
        imageMatrix = transform
    }

    private fun constrainImage() {
        val image = fittedDrawable ?: return
        bounds.set(0f, 0f, image.intrinsicWidth.toFloat(), image.intrinsicHeight.toFloat())
        transform.mapRect(bounds)
        // 短边保持居中，长边拖到边缘时停止，避免拖出空白。
        transform.postTranslate(
            edgeOffset(bounds.left, bounds.right, width.toFloat()),
            edgeOffset(bounds.top, bounds.bottom, height.toFloat()),
        )
        imageMatrix = transform
    }

    private fun edgeOffset(start: Float, end: Float, viewport: Float): Float = when {
        end - start <= viewport -> (viewport - start - end) / 2f
        start > 0f -> -start
        end < viewport -> viewport - end
        else -> 0f
    }
}
