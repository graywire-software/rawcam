/*
 * Copyright 2020 The Android Open Source Project
 * Modified by Graywire Software for RawCam
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.graywire.rawcam

import android.content.Context
import android.util.AttributeSet
import android.view.SurfaceView
import kotlin.math.roundToInt

/**
 * A [SurfaceView] that sizes itself to fit inside its layout bounds while matching
 * the configured camera preview aspect ratio without cropping or distortion.
 */
class AutoFitSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : SurfaceView(context, attrs, defStyleAttr) {

    private var aspectRatio = 0f

    /**
     * Sets the target aspect ratio from the camera preview dimensions.
     */
    fun setAspectRatio(width: Int, height: Int) {
        require(width > 0 && height > 0) { "Preview dimensions must be positive" }
        val newRatio = width.toFloat() / height.toFloat()
        if (aspectRatio != newRatio) {
            aspectRatio = newRatio
            requestLayout()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        if (aspectRatio == 0f || width == 0 || height == 0) {
            setMeasuredDimension(width, height)
            return
        }

        val targetRatio = if (width >= height) aspectRatio else 1f / aspectRatio
        val newWidth: Int
        val newHeight: Int
        if (width < height * targetRatio) {
            newWidth = width
            newHeight = (width / targetRatio).roundToInt()
        } else {
            newHeight = height
            newWidth = (height * targetRatio).roundToInt()
        }
        setMeasuredDimension(newWidth, newHeight)
    }
}
