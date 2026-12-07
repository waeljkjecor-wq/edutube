package com.edutube.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView

/** صورة قابلة للتكبير: إصبعان للتكبير، نقرتان للتكبير/الرجوع، وسحب للتنقل. */
class ZoomImageView(context: Context) : ImageView(context) {
    private val base = Matrix()
    private val user = Matrix()
    private val shown = Matrix()
    private var userScale = 1f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val target = (userScale * detector.scaleFactor).coerceIn(1f, 6f)
            val f = target / userScale
            userScale = target
            user.postScale(f, f, detector.focusX, detector.focusY)
            applyMatrix()
            return true
        }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (userScale > 1f) {
                user.postTranslate(-distanceX, -distanceY)
                applyMatrix()
            }
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (userScale > 1f) {
                user.reset()
                userScale = 1f
            } else {
                user.postScale(2.5f, 2.5f, e.x, e.y)
                userScale = 2.5f
            }
            applyMatrix()
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
    }

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(drawable)
        user.reset()
        userScale = 1f
        computeBase()
        applyMatrix()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeBase()
        applyMatrix()
    }

    private fun computeBase() {
        val d = drawable ?: return
        if (width == 0 || height == 0 || d.intrinsicWidth <= 0 || d.intrinsicHeight <= 0) return
        base.setRectToRect(
            RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat()),
            RectF(0f, 0f, width.toFloat(), height.toFloat()),
            Matrix.ScaleToFit.CENTER
        )
    }

    /** يطبّق التكبير ويمنع خروج الصورة عن حدود الشاشة. */
    private fun applyMatrix() {
        val d = drawable ?: return
        shown.set(base)
        shown.postConcat(user)
        val r = RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        shown.mapRect(r)
        var dx = 0f
        var dy = 0f
        if (r.width() <= width) dx = (width - r.width()) / 2f - r.left
        else if (r.left > 0) dx = -r.left
        else if (r.right < width) dx = width - r.right
        if (r.height() <= height) dy = (height - r.height()) / 2f - r.top
        else if (r.top > 0) dy = -r.top
        else if (r.bottom < height) dy = height - r.bottom
        if (dx != 0f || dy != 0f) {
            user.postTranslate(dx, dy)
            shown.postTranslate(dx, dy)
        }
        imageMatrix = shown
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestures.onTouchEvent(event)
        if (userScale > 1f || event.pointerCount > 1) parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }
}
